package ec.gob.sumak.media.application;

import ec.gob.sumak.media.application.CompleteMediaValidationCommand.Outcome;
import ec.gob.sumak.media.application.port.Caller;
import ec.gob.sumak.media.application.port.CommandLog;
import ec.gob.sumak.media.application.port.EventOutbox;
import ec.gob.sumak.media.application.port.MediaEvent;
import ec.gob.sumak.media.application.port.MediaRepository;
import ec.gob.sumak.media.application.port.UnitOfWork;
import ec.gob.sumak.media.domain.MediaObject;
import ec.gob.sumak.media.domain.MediaStatus;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Applies the verdict of the validation worker: QUARANTINED becomes READY or REJECTED. The worker
 * must name the exact object it checked; any difference from what was authorized rejects the media.
 * State, variants, idempotency record and the MediaUploaded or MediaRejected event commit in one
 * transaction, with the media row locked first. A retry of the same task returns the first answer
 * and writes nothing.
 */
public final class CompleteMediaValidationService {
  static final String OPERATION = "CompleteMediaValidation";
  private static final Logger LOG = LoggerFactory.getLogger(CompleteMediaValidationService.class);

  private final MediaRepository media;
  private final CommandLog commands;
  private final EventOutbox outbox;
  private final UnitOfWork unitOfWork;
  private final Clock clock;
  private final Supplier<UUID> ids;

  public CompleteMediaValidationService(
      MediaRepository media,
      CommandLog commands,
      EventOutbox outbox,
      UnitOfWork unitOfWork,
      Clock clock,
      Supplier<UUID> ids) {
    this.media = media;
    this.commands = commands;
    this.outbox = outbox;
    this.unitOfWork = unitOfWork;
    this.clock = clock;
    this.ids = ids;
  }

  /** {@code caller} must already be authorized as the validation worker. */
  public ValidationResult complete(CompleteMediaValidationCommand command, Caller caller) {
    return unitOfWork.execute(() -> completeLocked(command, caller));
  }

  private ValidationResult completeLocked(CompleteMediaValidationCommand command, Caller caller) {
    var actor = caller.accountRef();
    var object = media.lockMedia(command.mediaId()).orElseThrow(IntentNotFoundException::new);
    var digest = digest(command);
    var prior = commands.find(actor, OPERATION, command.taskId());
    if (prior.isPresent()) {
      if (!prior.get().requestDigest().equals(digest)) {
        throw new IdempotencyConflictException();
      }
      LOG.atInfo()
          .addKeyValue("operation", "complete_media_validation")
          .log("task {} replayed for media {}", command.taskId(), object.id());
      return new ValidationResult(object.id(), object.status(), object.version());
    }
    var reason =
        command.outcome() == Outcome.REJECTED ? command.reasonCode() : mismatch(object, command);
    var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    MediaObject next;
    List<ec.gob.sumak.media.domain.MediaVariant> variants;
    if (reason == null) {
      next = object.withCapture(command.capture()).accepted(now);
      variants = command.variants();
    } else {
      next = object.rejected();
      variants = List.of();
    }
    media.saveValidation(next, variants);
    if (!commands.record(
        actor, OPERATION, command.taskId(), new CommandLog.Entry(digest, next.id(), reason))) {
      throw new IdempotencyConflictException();
    }
    outbox.add(
        new MediaEvent(
            ids.get(),
            now,
            reason == null ? MediaEvent.Type.MEDIA_UPLOADED : MediaEvent.Type.MEDIA_REJECTED,
            next.id(),
            next.version(),
            next.resourceKind(),
            next.status(),
            reason));
    log(next, reason);
    return new ValidationResult(next.id(), next.status(), next.version());
  }

  /** The first difference between the authorized object and the one the worker checked. */
  private static String mismatch(MediaObject object, CompleteMediaValidationCommand command) {
    if (!command.objectVersion().equals(object.objectVersion())) {
      return "OBJECT_VERSION_MISMATCH";
    }
    if (!command.sha256().equals(object.sha256())) {
      return "CHECKSUM_MISMATCH";
    }
    if (command.sizeBytes() != object.sizeBytes()) {
      return "SIZE_MISMATCH";
    }
    if (!command.contentType().equalsIgnoreCase(object.contentType())) {
      return "TYPE_MISMATCH";
    }
    return null;
  }

  /** Coordinates are not part of the digest or of any log line. */
  private static String digest(CompleteMediaValidationCommand c) {
    return Digests.of(
        c.mediaId()
            + "|"
            + c.objectVersion()
            + "|"
            + c.sha256()
            + "|"
            + c.sizeBytes()
            + "|"
            + c.contentType().toLowerCase(java.util.Locale.ROOT)
            + "|"
            + c.outcome()
            + "|"
            + c.reasonCode()
            + "|"
            + c.variants().size());
  }

  private static void log(MediaObject next, String reason) {
    if (next.status() == MediaStatus.REJECTED) {
      LOG.atWarn()
          .addKeyValue("operation", "complete_media_validation")
          .addKeyValue("error_code", reason)
          .log("media {} rejected by validation", next.id());
    } else {
      LOG.atInfo()
          .addKeyValue("operation", "complete_media_validation")
          .log("media {} is ready, version {}", next.id(), next.version());
    }
  }
}
