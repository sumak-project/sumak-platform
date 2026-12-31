package ec.gob.sumak.voteeligibility.application;

import ec.gob.sumak.voteeligibility.application.port.EventOutbox;
import ec.gob.sumak.voteeligibility.application.port.IdempotencyEntry;
import ec.gob.sumak.voteeligibility.application.port.IdempotencyStore;
import ec.gob.sumak.voteeligibility.application.port.UnitOfWork;
import ec.gob.sumak.voteeligibility.application.port.VoteProcessRepository;
import ec.gob.sumak.voteeligibility.domain.OptionNotFoundException;
import ec.gob.sumak.voteeligibility.domain.VoteOption;
import ec.gob.sumak.voteeligibility.domain.VoteProcess;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Command side of the administration of an existing process: update its text and window, add or
 * revise an option with its projects (all DRAFT only, because the ballot snapshot is frozen when
 * the process opens) and close an OPEN process. Every command is idempotent by command id and
 * guarded by the row version the caller last read; the state change, its idempotency record and its
 * outbox event commit in one transaction. Logs carry identifiers only; titles and texts are never
 * logged.
 */
public final class ManageVoteProcessService {
  private static final String SCOPE = "vote-process";
  private static final Logger LOG = LoggerFactory.getLogger(ManageVoteProcessService.class);

  private final VoteProcessRepository processes;
  private final IdempotencyStore idempotency;
  private final UnitOfWork unitOfWork;
  private final EventOutbox outbox;
  private final Clock clock;

  public ManageVoteProcessService(
      VoteProcessRepository processes,
      IdempotencyStore idempotency,
      UnitOfWork unitOfWork,
      EventOutbox outbox,
      Clock clock) {
    this.processes = processes;
    this.idempotency = idempotency;
    this.unitOfWork = unitOfWork;
    this.outbox = outbox;
    this.clock = clock;
  }

  public VoteProcessReceipt update(UpdateVoteProcessCommand c) {
    return run(
        "UpdateVoteProcess",
        c.commandId(),
        c.processId(),
        c.expectedVersion(),
        c.toString(),
        (process, now) -> process.revise(c.title(), c.opensAt(), c.closesAt(), c.text(), now),
        VoteProcessChangedEvent.CONTENT_CHANGED,
        p -> new VoteProcessReceipt(p.id(), p.status(), p.rowVersion()));
  }

  public VoteProcessReceipt close(CloseVoteProcessCommand c) {
    return run(
        "CloseVoteProcess",
        c.commandId(),
        c.processId(),
        c.expectedVersion(),
        c.toString(),
        (process, now) -> process.close(now),
        VoteProcessChangedEvent.CLOSED,
        p -> new VoteProcessReceipt(p.id(), p.status(), p.rowVersion()));
  }

  public VoteOptionReceipt addOption(AddVoteOptionCommand c) {
    var draft = c.option();
    return run(
        "AddVoteOption",
        c.commandId(),
        c.processId(),
        c.expectedVersion(),
        c.toString(),
        (process, now) ->
            process.withOption(
                VoteOption.create(
                    UUID.randomUUID(),
                    draft.programRef(),
                    draft.parishRef(),
                    draft.displayLabel(),
                    draft.position(),
                    draft.presentation(),
                    OptionContent.projects(draft.projects()),
                    now),
                now),
        VoteProcessChangedEvent.CONTENT_CHANGED,
        p ->
            new VoteOptionReceipt(
                p.id(),
                p.options().stream()
                    .filter(o -> o.programRef().equals(draft.programRef()))
                    .findFirst()
                    .orElseThrow(OptionNotFoundException::new)
                    .id(),
                p.status(),
                p.rowVersion()));
  }

  public VoteOptionReceipt updateOption(UpdateVoteOptionCommand c) {
    return run(
        "UpdateVoteOption",
        c.commandId(),
        c.processId(),
        c.expectedVersion(),
        c.toString(),
        (process, now) -> {
          var current = process.option(c.optionId()).orElseThrow(OptionNotFoundException::new);
          return process.withOptionReplaced(
              current.revised(
                  c.parishRef(),
                  c.displayLabel(),
                  c.enabled(),
                  c.position(),
                  c.presentation(),
                  OptionContent.projects(c.projects()),
                  now),
              now);
        },
        VoteProcessChangedEvent.CONTENT_CHANGED,
        p -> new VoteOptionReceipt(p.id(), c.optionId(), p.status(), p.rowVersion()));
  }

  private <R> R run(
      String operation,
      UUID commandId,
      UUID processId,
      long expectedVersion,
      String canonical,
      BiFunction<VoteProcess, Instant, VoteProcess> change,
      String eventType,
      Function<VoteProcess, R> receipt) {
    var digest = Digests.of(canonical);
    var prior = idempotency.find(SCOPE, operation, commandId);
    if (prior.isPresent()) {
      return replay(operation, prior.get(), digest, commandId, receipt);
    }
    return unitOfWork.execute(
        () ->
            apply(
                operation,
                commandId,
                processId,
                expectedVersion,
                digest,
                change,
                eventType,
                receipt));
  }

  @SuppressWarnings("java:S107") // private helper threading one command through the flow
  private <R> R apply(
      String operation,
      UUID commandId,
      UUID processId,
      long expectedVersion,
      String digest,
      BiFunction<VoteProcess, Instant, VoteProcess> change,
      String eventType,
      Function<VoteProcess, R> receipt) {
    var registered =
        idempotency.register(new IdempotencyEntry(SCOPE, operation, commandId, digest, processId));
    if (!registered) {
      var winner =
          idempotency
              .find(SCOPE, operation, commandId)
              .orElseThrow(IdempotencyConflictException::new);
      return replay(operation, winner, digest, commandId, receipt);
    }
    var process = processes.findById(processId).orElseThrow(VoteProcessNotFoundException::new);
    if (process.rowVersion() != expectedVersion) {
      LOG.atWarn()
          .addKeyValue("operation", logOperation(operation))
          .addKeyValue("error_code", "VERSION_CONFLICT")
          .log("vote process {} is at another version than expected", processId);
      throw new VersionConflictException();
    }
    var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    VoteProcess changed;
    try {
      changed = change.apply(process, now);
    } catch (RuntimeException rejected) {
      LOG.atWarn()
          .addKeyValue("operation", logOperation(operation))
          .addKeyValue("error_code", rejected.getClass().getSimpleName())
          .log("command {} rejected for vote process {}", commandId, processId);
      throw rejected;
    }
    if (!processes.update(changed, process.rowVersion())) {
      LOG.atWarn()
          .addKeyValue("operation", logOperation(operation))
          .addKeyValue("error_code", "VERSION_CONFLICT")
          .log("vote process {} changed while the command ran", processId);
      throw new VersionConflictException();
    }
    outbox.add(
        VoteProcessChangedEvent.of(
            eventType, UUID.randomUUID(), changed.id(), changed.rowVersion(), now));
    LOG.atInfo()
        .addKeyValue("operation", logOperation(operation))
        .log(
            "vote process {} moved to version {} by command {}",
            changed.id(),
            changed.rowVersion(),
            commandId);
    return receipt.apply(changed);
  }

  private <R> R replay(
      String operation,
      IdempotencyEntry entry,
      String digest,
      UUID commandId,
      Function<VoteProcess, R> receipt) {
    if (!entry.requestDigest().equals(digest)) {
      LOG.atWarn()
          .addKeyValue("operation", logOperation(operation))
          .addKeyValue("error_code", "IDEMPOTENCY_CONFLICT")
          .log("command {} reused with different content", commandId);
      throw new IdempotencyConflictException();
    }
    var stored =
        processes.findById(entry.resourceRef()).orElseThrow(IdempotencyConflictException::new);
    LOG.atInfo()
        .addKeyValue("operation", logOperation(operation))
        .log("command {} replayed as vote process {}", commandId, stored.id());
    return receipt.apply(stored);
  }

  private static String logOperation(String operation) {
    return operation.replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase(java.util.Locale.ROOT);
  }
}
