package ec.gob.sumak.works.application;

import ec.gob.sumak.works.application.port.Caller;
import ec.gob.sumak.works.application.port.CommandLog;
import ec.gob.sumak.works.application.port.EventOutbox;
import ec.gob.sumak.works.application.port.UnitOfWork;
import ec.gob.sumak.works.application.port.WorkPublished;
import ec.gob.sumak.works.application.port.WorkRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Publishes a draft work. State, history, idempotency record and outbox event commit in one
 * transaction. The work row is locked first, so concurrent commands on one work are serialized.
 */
public final class PublishWorkService {
  private static final Logger LOG = LoggerFactory.getLogger(PublishWorkService.class);

  private final WorkRepository works;
  private final CommandLog commands;
  private final EventOutbox outbox;
  private final UnitOfWork unitOfWork;
  private final Clock clock;

  public PublishWorkService(
      WorkRepository works,
      CommandLog commands,
      EventOutbox outbox,
      UnitOfWork unitOfWork,
      Clock clock) {
    this.works = works;
    this.commands = commands;
    this.outbox = outbox;
    this.unitOfWork = unitOfWork;
    this.clock = clock;
  }

  /** {@code caller} must already hold the publisher role; its scope is checked here. */
  public PublicationResult publish(PublishWorkCommand command, Caller caller) {
    return unitOfWork.execute(() -> publishLocked(command, caller));
  }

  private PublicationResult publishLocked(PublishWorkCommand command, Caller caller) {
    var work = works.lock(command.workRef()).orElseThrow(WorkNotFoundException::new);
    AuthorizeWorksAccessService.requireScope(caller, work);
    var digest = digest(command);
    var actor = caller.accountRef();
    var prior = commands.find(actor, command.commandId());
    if (prior.isPresent()) {
      var entry = prior.get();
      if (!entry.requestDigest().equals(digest)) {
        throw new IdempotencyConflictException();
      }
      LOG.atInfo()
          .addKeyValue("operation", "publish_work")
          .log("command {} replayed for work {}", command.commandId(), entry.workRef());
      return new PublicationResult(entry.workRef(), entry.publicationVersion(), entry.version());
    }
    if (work.version() != command.expectedVersion()) {
      throw new StaleWorkVersionException();
    }
    var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    var published = work.publish(command.incidentRef(), now);
    works.savePublication(work, published, actor);
    if (!commands.record(
        actor,
        command.commandId(),
        new CommandLog.Entry(
            digest, published.id(), published.publicationVersion(), published.version()))) {
      throw new IdempotencyConflictException();
    }
    outbox.add(
        new WorkPublished(
            UUID.randomUUID(),
            now,
            published.id(),
            published.version(),
            published.parishRef(),
            published.publicationVersion(),
            published.incidentRef()));
    LOG.atInfo()
        .addKeyValue("operation", "publish_work")
        .log(
            "work {} publication version {} recorded",
            published.id(),
            published.publicationVersion());
    return new PublicationResult(
        published.id(), published.publicationVersion(), published.version());
  }

  private static String digest(PublishWorkCommand command) {
    var canonical =
        command.workRef() + "|" + command.expectedVersion() + "|" + command.incidentRef();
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
