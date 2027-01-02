package ec.gob.sumak.voteeligibility.application;

import ec.gob.sumak.voteeligibility.application.port.IdempotencyEntry;
import ec.gob.sumak.voteeligibility.application.port.IdempotencyStore;
import ec.gob.sumak.voteeligibility.application.port.UnitOfWork;
import ec.gob.sumak.voteeligibility.application.port.VoteProcessRepository;
import ec.gob.sumak.voteeligibility.domain.InvalidVoteProcessException;
import ec.gob.sumak.voteeligibility.domain.VoteOption;
import ec.gob.sumak.voteeligibility.domain.VoteProcess;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Command side: creates a vote process in DRAFT. Idempotent by command id: the same id and content
 * returns the same process, other content is a conflict. The transactional outbox table and port
 * exist but NO event is emitted in this slice (the first fact, VoteProcessPrepared, needs the
 * ballot snapshot of a later slice). References are stored unvalidated. Logs carry identifiers
 * only.
 */
public final class CreateVoteProcessService {
  static final String OPERATION = "CreateVoteProcess";
  private static final String SCOPE = "vote-process";
  private static final Logger LOG = LoggerFactory.getLogger(CreateVoteProcessService.class);

  private final VoteProcessRepository processes;
  private final IdempotencyStore idempotency;
  private final UnitOfWork unitOfWork;
  private final Clock clock;

  public CreateVoteProcessService(
      VoteProcessRepository processes,
      IdempotencyStore idempotency,
      UnitOfWork unitOfWork,
      Clock clock) {
    this.processes = processes;
    this.idempotency = idempotency;
    this.unitOfWork = unitOfWork;
    this.clock = clock;
  }

  public VoteProcessReceipt create(CreateVoteProcessCommand command) {
    var digest = Digests.of(canonical(command));
    var prior = idempotency.find(SCOPE, OPERATION, command.commandId());
    if (prior.isPresent()) {
      return replay(prior.get(), digest, command);
    }
    return unitOfWork.execute(() -> store(command, digest));
  }

  private VoteProcessReceipt store(CreateVoteProcessCommand command, String digest) {
    var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    VoteProcess process;
    try {
      process = build(command, now);
    } catch (InvalidVoteProcessException invalid) {
      LOG.atWarn()
          .addKeyValue("operation", "create_vote_process")
          .addKeyValue("error_code", "INVALID_REQUEST")
          .log("command {} rejected: {}", command.commandId(), invalid.getMessage());
      throw invalid;
    }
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
    processes.add(process);
    LOG.atInfo()
        .addKeyValue("operation", "create_vote_process")
        .log("vote process {} created in DRAFT for command {}", process.id(), command.commandId());
    return receipt(process);
  }

  private static VoteProcess build(CreateVoteProcessCommand command, java.time.Instant now) {
    var options =
        command.options().stream()
            .map(
                o ->
                    VoteOption.create(
                        UUID.randomUUID(),
                        o.programRef(),
                        o.parishRef(),
                        o.displayLabel(),
                        o.position(),
                        o.presentation(),
                        OptionContent.projects(o.projects()),
                        now))
            .toList();
    return VoteProcess.draft(
        UUID.randomUUID(),
        command.title(),
        command.opensAt(),
        command.closesAt(),
        command.ruleRef(),
        command.protocolVersion(),
        command.territoryVersionRef(),
        options,
        command.text(),
        now);
  }

  private VoteProcessReceipt replay(
      IdempotencyEntry entry, String digest, CreateVoteProcessCommand command) {
    if (!entry.requestDigest().equals(digest)) {
      LOG.atWarn()
          .addKeyValue("operation", "create_vote_process")
          .addKeyValue("error_code", "IDEMPOTENCY_CONFLICT")
          .log("command {} reused with different content", command.commandId());
      throw new IdempotencyConflictException();
    }
    var stored =
        processes.findById(entry.resourceRef()).orElseThrow(IdempotencyConflictException::new);
    LOG.atInfo()
        .addKeyValue("operation", "create_vote_process")
        .log("command {} replayed as vote process {}", command.commandId(), stored.id());
    return receipt(stored);
  }

  private static VoteProcessReceipt receipt(VoteProcess process) {
    return new VoteProcessReceipt(process.id(), process.status(), process.rowVersion());
  }

  /** Canonical text of the content: option order does not matter. */
  private static String canonical(CreateVoteProcessCommand c) {
    var options =
        c.options().stream()
            .sorted(Comparator.comparing(o -> o.programRef().toString()))
            .map(
                o ->
                    o.programRef()
                        + ","
                        + o.parishRef()
                        + ","
                        + o.displayLabel()
                        + ","
                        + o.position()
                        + ","
                        + o.presentation()
                        + ","
                        + o.projects())
            .collect(Collectors.joining(";"));
    return String.join(
        "|",
        c.title(),
        c.opensAt().toString(),
        c.closesAt().toString(),
        c.ruleRef().toString(),
        c.protocolVersion(),
        String.valueOf(c.territoryVersionRef()),
        c.text().toString(),
        options);
  }
}
