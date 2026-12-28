package ec.gob.sumak.media.application;

import ec.gob.sumak.media.application.port.Caller;
import ec.gob.sumak.media.application.port.CommandLog;
import ec.gob.sumak.media.application.port.EventOutbox;
import ec.gob.sumak.media.application.port.MediaEvent;
import ec.gob.sumak.media.application.port.MediaRepository;
import ec.gob.sumak.media.application.port.StorageGateway;
import ec.gob.sumak.media.application.port.StorageGateway.StoredObject;
import ec.gob.sumak.media.application.port.UnitOfWork;
import ec.gob.sumak.media.domain.IntentStatus;
import ec.gob.sumak.media.domain.MediaObject;
import ec.gob.sumak.media.domain.MediaStatus;
import ec.gob.sumak.media.domain.UploadIntent;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Confirms a finished upload. The storage port verifies the object; a match moves the media to
 * QUARANTINED, a mismatch to REJECTED. State, idempotency record and outbox event commit in one
 * transaction. The intent row is locked first, so concurrent confirmations serialize.
 */
public final class ConfirmMediaUploadService {
  static final String OPERATION = "ConfirmMediaUpload";
  private static final Logger LOG = LoggerFactory.getLogger(ConfirmMediaUploadService.class);

  private final MediaRepository media;
  private final CommandLog commands;
  private final StorageGateway storage;
  private final EventOutbox outbox;
  private final UnitOfWork unitOfWork;
  private final Clock clock;
  private final Supplier<UUID> ids;

  public ConfirmMediaUploadService(
      MediaRepository media,
      CommandLog commands,
      StorageGateway storage,
      EventOutbox outbox,
      UnitOfWork unitOfWork,
      Clock clock,
      Supplier<UUID> ids) {
    this.media = media;
    this.commands = commands;
    this.storage = storage;
    this.outbox = outbox;
    this.unitOfWork = unitOfWork;
    this.clock = clock;
    this.ids = ids;
  }

  /** {@code caller} must already be an authenticated institutional caller. */
  public ConfirmationResult confirm(ConfirmMediaUploadCommand command, Caller caller) {
    return unitOfWork.execute(() -> confirmLocked(command, caller));
  }

  private ConfirmationResult confirmLocked(ConfirmMediaUploadCommand command, Caller caller) {
    var actor = caller.accountRef();
    var intent = media.lockIntent(command.intentId()).orElseThrow(IntentNotFoundException::new);
    if (!intent.requestedByRef().equals(actor)) {
      // Another account's intent looks the same as a missing one.
      throw new IntentNotFoundException();
    }
    var object = media.findMedia(intent.mediaId()).orElseThrow(IntentNotFoundException::new);
    var digest = Digests.of(command.intentId() + "|" + command.sha256());
    var prior = commands.find(actor, OPERATION, command.commandId());
    if (prior.isPresent()) {
      if (!prior.get().requestDigest().equals(digest)) {
        throw new IdempotencyConflictException();
      }
      LOG.atInfo()
          .addKeyValue("operation", "confirm_media_upload")
          .log("command {} replayed for media {}", command.commandId(), object.id());
      return new ConfirmationResult(
          object.id(), object.status(), prior.get().resultCode(), object.version());
    }
    if (intent.status() != IntentStatus.ISSUED) {
      throw new IntentNotActiveException();
    }
    var stored =
        storage
            .inspect(object.bucketClass(), object.objectKey())
            .orElseThrow(ObjectNotUploadedException::new);
    var reason = mismatch(intent, command.sha256(), stored);
    var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    var next =
        reason == null
            ? object.uploaded().quarantined(stored.objectVersion())
            : object.uploaded().rejected();
    media.saveConfirmation(next, intent.confirmed(now));
    if (!commands.record(
        actor, OPERATION, command.commandId(), new CommandLog.Entry(digest, intent.id(), reason))) {
      throw new IdempotencyConflictException();
    }
    outbox.add(
        new MediaEvent(
            ids.get(),
            now,
            reason == null
                ? MediaEvent.Type.MEDIA_UPLOAD_CONFIRMED
                : MediaEvent.Type.MEDIA_REJECTED,
            next.id(),
            next.version(),
            next.resourceKind(),
            next.status(),
            reason));
    log(next, reason);
    return new ConfirmationResult(next.id(), next.status(), reason, next.version());
  }

  /** The first difference between what was authorized and what was stored, or null. */
  private static String mismatch(UploadIntent intent, String clientSha, StoredObject stored) {
    if (!clientSha.equals(intent.expectedSha256())
        || !stored.sha256().equals(intent.expectedSha256())) {
      return "CHECKSUM_MISMATCH";
    }
    if (stored.sizeBytes() != intent.expectedSize()) {
      return "SIZE_MISMATCH";
    }
    if (!stored.contentType().equalsIgnoreCase(intent.expectedType())) {
      return "TYPE_MISMATCH";
    }
    return null;
  }

  private static void log(MediaObject next, String reason) {
    if (next.status() == MediaStatus.REJECTED) {
      LOG.atWarn()
          .addKeyValue("operation", "confirm_media_upload")
          .addKeyValue("error_code", reason)
          .log("media {} rejected on confirmation", next.id());
    } else {
      LOG.atInfo()
          .addKeyValue("operation", "confirm_media_upload")
          .log("media {} quarantined, version {}", next.id(), next.version());
    }
  }
}
