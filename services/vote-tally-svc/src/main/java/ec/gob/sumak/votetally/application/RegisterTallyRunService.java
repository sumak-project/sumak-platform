package ec.gob.sumak.votetally.application;

import ec.gob.sumak.votetally.application.port.IdempotencyEntry;
import ec.gob.sumak.votetally.application.port.IdempotencyStore;
import ec.gob.sumak.votetally.application.port.TallyRunRepository;
import ec.gob.sumak.votetally.application.port.UnitOfWork;
import ec.gob.sumak.votetally.domain.TallyRun;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Command side of the tally run registration. It only records a PENDING run: it does not read the
 * sealed set, verify the seal or count (slice 2). Idempotent by command id; a second command for
 * the same (process, seal version, algorithm) returns the existing run when the input hash matches
 * and is a conflict when it differs. Limitation: nothing here proves the process is closed.
 */
public final class RegisterTallyRunService {
  static final String OPERATION = "RegisterTallyRun";
  private static final String SCOPE = "vote-tally-run";
  private static final Logger LOG = LoggerFactory.getLogger(RegisterTallyRunService.class);

  private final TallyRunRepository runs;
  private final IdempotencyStore idempotency;
  private final UnitOfWork unitOfWork;
  private final Clock clock;

  public RegisterTallyRunService(
      TallyRunRepository runs, IdempotencyStore idempotency, UnitOfWork unitOfWork, Clock clock) {
    this.runs = runs;
    this.idempotency = idempotency;
    this.unitOfWork = unitOfWork;
    this.clock = clock;
  }

  public TallyReceipt register(RegisterTallyRunCommand command) {
    var digest =
        Digests.of(
            command.processRef()
                + "|"
                + command.sealVersion()
                + "|"
                + command.inputSetHash()
                + "|"
                + command.algorithmVersion());
    var prior = idempotency.find(SCOPE, OPERATION, command.commandId());
    if (prior.isPresent()) {
      return replay(prior.get(), digest, command);
    }
    return unitOfWork.execute(() -> create(command, digest));
  }

  private TallyReceipt create(RegisterTallyRunCommand command, String digest) {
    var run = existingOrNew(command);
    var registered =
        idempotency.register(
            new IdempotencyEntry(SCOPE, OPERATION, command.commandId(), digest, run.id()));
    if (!registered) {
      var winner =
          idempotency
              .find(SCOPE, OPERATION, command.commandId())
              .orElseThrow(IdempotencyConflictException::new);
      return replay(winner, digest, command);
    }
    LOG.atInfo()
        .addKeyValue("operation", "register_tally_run")
        .log("tally run {} registered for command {}", run.id(), command.commandId());
    return new TallyReceipt(run.id(), run.status());
  }

  private TallyRun existingOrNew(RegisterTallyRunCommand command) {
    var existing =
        runs.findByNaturalKey(
            command.processRef(), command.sealVersion(), command.algorithmVersion());
    if (existing.isPresent()) {
      return sameInput(existing.get(), command);
    }
    var run =
        TallyRun.register(
            UUID.randomUUID(),
            command.processRef(),
            command.sealVersion(),
            command.inputSetHash(),
            command.algorithmVersion(),
            clock.instant().truncatedTo(ChronoUnit.MICROS));
    if (runs.add(run)) {
      return run;
    }
    // Lost a race on the natural key: the winner's run is the answer.
    return sameInput(
        runs.findByNaturalKey(
                command.processRef(), command.sealVersion(), command.algorithmVersion())
            .orElseThrow(IdempotencyConflictException::new),
        command);
  }

  private static TallyRun sameInput(TallyRun existing, RegisterTallyRunCommand command) {
    if (!existing.inputSetHash().equals(command.inputSetHash())) {
      LOG.atWarn()
          .addKeyValue("operation", "register_tally_run")
          .addKeyValue("error_code", "IDEMPOTENCY_CONFLICT")
          .log("run {} already exists for this seal with another input hash", existing.id());
      throw new IdempotencyConflictException();
    }
    return existing;
  }

  private TallyReceipt replay(
      IdempotencyEntry entry, String digest, RegisterTallyRunCommand command) {
    if (!entry.requestDigest().equals(digest)) {
      LOG.atWarn()
          .addKeyValue("operation", "register_tally_run")
          .addKeyValue("error_code", "IDEMPOTENCY_CONFLICT")
          .log("command {} reused with different content", command.commandId());
      throw new IdempotencyConflictException();
    }
    var stored = runs.findById(entry.resourceRef()).orElseThrow(IdempotencyConflictException::new);
    LOG.atInfo()
        .addKeyValue("operation", "register_tally_run")
        .log("command {} replayed as run {}", command.commandId(), stored.id());
    return new TallyReceipt(stored.id(), stored.status());
  }
}
