package ec.gob.sumak.voteeligibility.application;

import ec.gob.sumak.voteeligibility.application.port.BallotInstallRequest;
import ec.gob.sumak.voteeligibility.application.port.BallotRejectedException;
import ec.gob.sumak.voteeligibility.application.port.BallotSnapshotInstaller;
import ec.gob.sumak.voteeligibility.application.port.BallotUnavailableException;
import ec.gob.sumak.voteeligibility.application.port.EligibilitySnapshotBuilder;
import ec.gob.sumak.voteeligibility.application.port.EventOutbox;
import ec.gob.sumak.voteeligibility.application.port.IdempotencyEntry;
import ec.gob.sumak.voteeligibility.application.port.IdempotencyStore;
import ec.gob.sumak.voteeligibility.application.port.UnitOfWork;
import ec.gob.sumak.voteeligibility.application.port.VoteProcessRepository;
import ec.gob.sumak.voteeligibility.domain.VoteProcess;
import ec.gob.sumak.voteeligibility.domain.VoteProcessStateException;
import ec.gob.sumak.voteeligibility.domain.VoteProcessStatus;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Command side: opens a DRAFT process. The flow is: validate (state and version), build the
 * snapshot, install it in the urna (outside any database transaction; the urna call is idempotent
 * by command id and by process hash, so a retry is safe), and only when the urna accepted it, in
 * one local transaction: register the idempotency record, move the process to OPEN with the hash
 * and write the VoteProcessPrepared outbox event. A rejection or outage leaves the process in DRAFT
 * with no idempotency record, so the same command can be retried. A retry after success is answered
 * from the idempotency record and does not call the urna again. Logs carry identifiers only; no
 * voter data exists in this flow.
 */
public final class OpenVoteProcessService {
  static final String OPERATION = "OpenVoteProcess";
  private static final String SCOPE = "vote-process";
  private static final Logger LOG = LoggerFactory.getLogger(OpenVoteProcessService.class);

  private final VoteProcessRepository processes;
  private final IdempotencyStore idempotency;
  private final UnitOfWork unitOfWork;
  private final EventOutbox outbox;
  private final EligibilitySnapshotBuilder snapshots;
  private final BallotSnapshotInstaller installer;
  private final Clock clock;

  @SuppressWarnings("java:S107") // one injected port per collaborator
  public OpenVoteProcessService(
      VoteProcessRepository processes,
      IdempotencyStore idempotency,
      UnitOfWork unitOfWork,
      EventOutbox outbox,
      EligibilitySnapshotBuilder snapshots,
      BallotSnapshotInstaller installer,
      Clock clock) {
    this.processes = processes;
    this.idempotency = idempotency;
    this.unitOfWork = unitOfWork;
    this.outbox = outbox;
    this.snapshots = snapshots;
    this.installer = installer;
    this.clock = clock;
  }

  public OpenVoteProcessReceipt open(OpenVoteProcessCommand command) {
    var digest = Digests.of(command.processId() + "|" + command.expectedVersion());
    var prior = idempotency.find(SCOPE, OPERATION, command.commandId());
    if (prior.isPresent()) {
      return replay(prior.get(), digest, command);
    }
    var process =
        processes.findById(command.processId()).orElseThrow(VoteProcessNotFoundException::new);
    if (process.status() != VoteProcessStatus.DRAFT) {
      LOG.atWarn()
          .addKeyValue("operation", "open_vote_process")
          .addKeyValue("error_code", "PROCESS_NOT_DRAFT")
          .log("vote process {} is {} and cannot be opened", process.id(), process.status());
      throw new VoteProcessStateException("only a DRAFT process can be opened");
    }
    if (process.rowVersion() != command.expectedVersion()) {
      LOG.atWarn()
          .addKeyValue("operation", "open_vote_process")
          .addKeyValue("error_code", "VERSION_CONFLICT")
          .log("vote process {} is at another version than expected", process.id());
      throw new VersionConflictException();
    }
    LOG.atInfo()
        .addKeyValue("operation", "open_vote_process")
        .log("opening vote process {} for command {}", process.id(), command.commandId());
    var snapshot = snapshots.build(process);
    install(command, process, snapshot);
    return unitOfWork.execute(() -> commit(command, digest, process, snapshot.snapshotHash()));
  }

  private void install(
      OpenVoteProcessCommand command,
      VoteProcess process,
      ec.gob.sumak.voteeligibility.application.port.EligibilitySnapshot snapshot) {
    var options =
        process.options().stream()
            .filter(o -> o.enabled())
            .map(o -> new BallotInstallRequest.Option(o.id(), o.parishRef().orElse(null)))
            .toList();
    var request =
        new BallotInstallRequest(
            command.commandId(),
            process.id(),
            snapshot,
            options,
            process.opensAt(),
            process.closesAt(),
            process.protocolVersion(),
            process.ruleRef().toString());
    try {
      installer.install(request);
    } catch (BallotRejectedException rejected) {
      LOG.atWarn()
          .addKeyValue("operation", "open_vote_process")
          .addKeyValue("error_code", "BALLOT_REJECTED")
          .log(
              "ballot rejected the snapshot of vote process {}: {}",
              process.id(),
              rejected.reason());
      throw rejected;
    } catch (BallotUnavailableException unavailable) {
      LOG.atError()
          .addKeyValue("operation", "open_vote_process")
          .addKeyValue("error_code", "BALLOT_UNAVAILABLE")
          .log("ballot unavailable while opening vote process {}", process.id());
      throw unavailable;
    }
  }

  private OpenVoteProcessReceipt commit(
      OpenVoteProcessCommand command, String digest, VoteProcess process, String snapshotHash) {
    var registered =
        idempotency.register(
            new IdempotencyEntry(SCOPE, OPERATION, command.commandId(), digest, process.id()));
    if (!registered) {
      var winner =
          idempotency
              .find(SCOPE, OPERATION, command.commandId())
              .orElseThrow(IdempotencyConflictException::new);
      return replay(winner, digest, command);
    }
    var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    var opened = process.open(snapshotHash, now);
    if (!processes.update(opened, process.rowVersion())) {
      LOG.atWarn()
          .addKeyValue("operation", "open_vote_process")
          .addKeyValue("error_code", "VERSION_CONFLICT")
          .log("vote process {} changed while the snapshot was being installed", process.id());
      throw new VersionConflictException();
    }
    outbox.add(
        VoteProcessPreparedEvent.of(
            UUID.randomUUID(),
            opened.id(),
            opened.ruleRef(),
            snapshotHash,
            opened.rowVersion(),
            now));
    LOG.atInfo()
        .addKeyValue("operation", "open_vote_process")
        .log(
            "vote process {} opened at version {} for command {}",
            opened.id(),
            opened.rowVersion(),
            command.commandId());
    return receipt(opened);
  }

  private OpenVoteProcessReceipt replay(
      IdempotencyEntry entry, String digest, OpenVoteProcessCommand command) {
    if (!entry.requestDigest().equals(digest)) {
      LOG.atWarn()
          .addKeyValue("operation", "open_vote_process")
          .addKeyValue("error_code", "IDEMPOTENCY_CONFLICT")
          .log("command {} reused with different content", command.commandId());
      throw new IdempotencyConflictException();
    }
    var stored =
        processes.findById(entry.resourceRef()).orElseThrow(IdempotencyConflictException::new);
    LOG.atInfo()
        .addKeyValue("operation", "open_vote_process")
        .log("command {} replayed as vote process {}", command.commandId(), stored.id());
    return receipt(stored);
  }

  private static OpenVoteProcessReceipt receipt(VoteProcess process) {
    return new OpenVoteProcessReceipt(
        process.id(),
        process.status(),
        process.rowVersion(),
        process.snapshotHash().orElseThrow(IdempotencyConflictException::new));
  }
}
