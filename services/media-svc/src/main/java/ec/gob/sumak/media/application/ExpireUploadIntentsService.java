package ec.gob.sumak.media.application;

import ec.gob.sumak.media.application.port.EventOutbox;
import ec.gob.sumak.media.application.port.MediaEvent;
import ec.gob.sumak.media.application.port.MediaRepository;
import ec.gob.sumak.media.application.port.StorageGateway;
import ec.gob.sumak.media.application.port.StorageUnavailableException;
import ec.gob.sumak.media.application.port.UnitOfWork;
import ec.gob.sumak.media.domain.MediaObject;
import java.time.Clock;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Closes upload intents nobody finished. An issued intent stays renewable for a grace period after
 * its expiry (RF-MEDIA-03); after that it becomes EXPIRED, its pending media DELETED, and a
 * MediaExpired event is written in the same transaction. Removing a possible orphan object comes
 * after the commit and its failure never undoes the expiry.
 */
public final class ExpireUploadIntentsService {
  private static final Logger LOG = LoggerFactory.getLogger(ExpireUploadIntentsService.class);

  private final MediaRepository media;
  private final StorageGateway storage;
  private final EventOutbox outbox;
  private final UnitOfWork unitOfWork;
  private final Clock clock;
  private final Supplier<UUID> ids;
  private final Duration grace;
  private final int batchSize;

  public ExpireUploadIntentsService(
      MediaRepository media,
      StorageGateway storage,
      EventOutbox outbox,
      UnitOfWork unitOfWork,
      Clock clock,
      Supplier<UUID> ids,
      Duration grace,
      int batchSize) {
    this.media = media;
    this.storage = storage;
    this.outbox = outbox;
    this.unitOfWork = unitOfWork;
    this.clock = clock;
    this.ids = ids;
    this.grace = grace;
    this.batchSize = batchSize;
  }

  /** Expires one batch and returns how many intents closed. */
  public int expireDue() {
    var expired = unitOfWork.execute(this::expireBatch);
    for (var object : expired) {
      try {
        storage.abort(object.bucketClass(), object.objectKey());
      } catch (StorageUnavailableException unavailable) {
        LOG.atWarn()
            .addKeyValue("operation", "expire_upload_intents")
            .addKeyValue("error_code", "STORAGE_UNAVAILABLE")
            .log("orphan cleanup of media {} postponed", object.id());
      }
    }
    return expired.size();
  }

  private java.util.List<MediaObject> expireBatch() {
    var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    var closed = new ArrayList<MediaObject>();
    for (var intent : media.lockExpiredIntents(now.minus(grace), batchSize)) {
      var object = media.findMedia(intent.mediaId()).orElseThrow(IntentNotFoundException::new);
      var next = object.expired();
      media.saveConfirmation(next, intent.expired(now));
      outbox.add(
          new MediaEvent(
              ids.get(),
              now,
              MediaEvent.Type.MEDIA_EXPIRED,
              next.id(),
              next.version(),
              next.resourceKind(),
              next.status(),
              null));
      LOG.atInfo()
          .addKeyValue("operation", "expire_upload_intents")
          .log("intent {} expired, media {} deleted", intent.id(), next.id());
      closed.add(next);
    }
    return closed;
  }
}
