package ec.gob.sumak.works.application;

import ec.gob.sumak.works.application.port.Caller;
import ec.gob.sumak.works.application.port.CommandLog;
import ec.gob.sumak.works.application.port.EventOutbox;
import ec.gob.sumak.works.application.port.UnitOfWork;
import ec.gob.sumak.works.application.port.WorkChanged;
import ec.gob.sumak.works.application.port.WorkRepository;
import ec.gob.sumak.works.domain.Work;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Creates and edits works and records their progress. State, history, idempotency record and the
 * {@code WorkChanged} outbox event commit in one transaction; the work row is locked first.
 */
public final class ManageWorkService {
  private static final Logger LOG = LoggerFactory.getLogger(ManageWorkService.class);
  static final String CREATE = "CreateWork";
  static final String UPDATE = "UpdateWork";
  static final String PROGRESS = "UpdateWorkProgress";

  private final WorkRepository works;
  private final CommandLog commands;
  private final EventOutbox outbox;
  private final UnitOfWork unitOfWork;
  private final Clock clock;
  private final Supplier<UUID> ids;

  public ManageWorkService(
      WorkRepository works,
      CommandLog commands,
      EventOutbox outbox,
      UnitOfWork unitOfWork,
      Clock clock,
      Supplier<UUID> ids) {
    this.works = works;
    this.commands = commands;
    this.outbox = outbox;
    this.unitOfWork = unitOfWork;
    this.clock = clock;
    this.ids = ids;
  }

  /** {@code caller} must already hold the manager role; the parish scope is checked here. */
  public PublicationResult create(ManageWorkCommands.Create command, Caller caller) {
    return unitOfWork.execute(
        () -> {
          AuthorizeWorksAccessService.requireParishScope(caller, command.spec().parishRef());
          var digest = digest(CREATE, command.spec());
          var replay = replay(caller, CREATE, command.commandId(), digest);
          if (replay != null) {
            return replay;
          }
          var spec = command.spec();
          if (works.cupInUse(spec.profile().cup(), null)) {
            throw new DuplicateCupException();
          }
          var work =
              Work.create(
                  ids.get(), spec.title(), spec.titleKi(), spec.parishRef(), spec.profile());
          works.insert(work, caller.accountRef());
          return finish(caller, CREATE, command.commandId(), digest, work, "CREATED");
        });
  }

  public PublicationResult update(ManageWorkCommands.Update command, Caller caller) {
    return unitOfWork.execute(
        () -> {
          var work = works.lock(command.workRef()).orElseThrow(WorkNotFoundException::new);
          AuthorizeWorksAccessService.requireScope(caller, work);
          var spec = command.spec();
          AuthorizeWorksAccessService.requireParishScope(caller, spec.parishRef());
          var digest = digest(UPDATE + command.workRef() + command.expectedVersion(), spec);
          var replay = replay(caller, UPDATE, command.commandId(), digest);
          if (replay != null) {
            return replay;
          }
          requireVersion(work, command.expectedVersion());
          if (works.cupInUse(spec.profile().cup(), work.id())) {
            throw new DuplicateCupException();
          }
          var changed = work.update(spec.title(), spec.titleKi(), spec.parishRef(), spec.profile());
          works.saveChange(work, changed, caller.accountRef(), "UPDATED");
          return finish(caller, UPDATE, command.commandId(), digest, changed, "UPDATED");
        });
  }

  public PublicationResult updateProgress(ManageWorkCommands.Progress command, Caller caller) {
    return unitOfWork.execute(
        () -> {
          var work = works.lock(command.workRef()).orElseThrow(WorkNotFoundException::new);
          AuthorizeWorksAccessService.requireScope(caller, work);
          var digest =
              sha(
                  PROGRESS
                      + command.workRef()
                      + command.expectedVersion()
                      + command.physicalProgress().stripTrailingZeros().toPlainString()
                      + command.financialProgress().stripTrailingZeros().toPlainString()
                      + command.phase());
          var replay = replay(caller, PROGRESS, command.commandId(), digest);
          if (replay != null) {
            return replay;
          }
          requireVersion(work, command.expectedVersion());
          var changed =
              work.updateProgress(
                  command.physicalProgress(), command.financialProgress(), command.phase());
          works.saveChange(work, changed, caller.accountRef(), "PROGRESS_UPDATED");
          return finish(caller, PROGRESS, command.commandId(), digest, changed, "PROGRESS_UPDATED");
        });
  }

  private PublicationResult replay(Caller caller, String operation, UUID commandId, String digest) {
    var prior = commands.find(caller.accountRef(), operation, commandId);
    if (prior.isEmpty()) {
      return null;
    }
    var entry = prior.get();
    if (!entry.requestDigest().equals(digest)) {
      throw new IdempotencyConflictException();
    }
    LOG.atInfo()
        .addKeyValue("operation", operation)
        .log("command {} replayed for work {}", commandId, entry.workRef());
    return new PublicationResult(entry.workRef(), entry.publicationVersion(), entry.version());
  }

  private PublicationResult finish(
      Caller caller, String operation, UUID commandId, String digest, Work saved, String change) {
    if (!commands.record(
        caller.accountRef(),
        operation,
        commandId,
        new CommandLog.Entry(digest, saved.id(), saved.publicationVersion(), saved.version()))) {
      throw new IdempotencyConflictException();
    }
    var profile = saved.profile();
    outbox.add(
        new WorkChanged(
            ids.get(),
            clock.instant().truncatedTo(ChronoUnit.MICROS),
            saved.id(),
            saved.version(),
            saved.parishRef(),
            change,
            saved.status().name(),
            profile.physicalProgress(),
            profile.financialProgress()));
    LOG.atInfo()
        .addKeyValue("operation", operation)
        .log("work {} {} at version {}", saved.id(), change, saved.version());
    return new PublicationResult(saved.id(), saved.publicationVersion(), saved.version());
  }

  private static void requireVersion(Work work, long expected) {
    if (work.version() != expected) {
      throw new StaleWorkVersionException();
    }
  }

  private static String digest(String prefix, WorkSpec spec) {
    return sha(prefix + "|" + spec);
  }

  private static String sha(String canonical) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256")
                  .digest(canonical.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException missing) {
      throw new IllegalStateException("SHA-256 is unavailable", missing);
    }
  }
}
