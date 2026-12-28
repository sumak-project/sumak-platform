package ec.gob.sumak.media.application;

import ec.gob.sumak.media.application.port.Caller;
import ec.gob.sumak.media.application.port.MediaRepository;
import ec.gob.sumak.media.application.port.StorageGateway;
import ec.gob.sumak.media.application.port.StorageGateway.UploadSpec;
import ec.gob.sumak.media.application.port.UnitOfWork;
import ec.gob.sumak.media.domain.MediaStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * RF-MEDIA-03: renews the upload target of the SAME intent when the first one expired. The intent
 * row is locked, its expiry moves and the storage port signs a new target after the commit; no
 * media object or intent is created. A confirmed, aborted or expired intent is refused.
 */
public final class RefreshUploadIntentService {
  private static final Logger LOG = LoggerFactory.getLogger(RefreshUploadIntentService.class);

  private final MediaRepository media;
  private final StorageGateway storage;
  private final UnitOfWork unitOfWork;
  private final Clock clock;
  private final Duration ttl;

  public RefreshUploadIntentService(
      MediaRepository media,
      StorageGateway storage,
      UnitOfWork unitOfWork,
      Clock clock,
      Duration ttl) {
    this.media = media;
    this.storage = storage;
    this.unitOfWork = unitOfWork;
    this.clock = clock;
    this.ttl = ttl;
  }

  /** {@code caller} must already be authorized to upload this kind of resource. */
  public UploadIntentResult refresh(UUID intentId, Caller caller) {
    var renewed = unitOfWork.execute(() -> renew(intentId, caller));
    var object = renewed.object();
    var target =
        storage.issueUploadTarget(
            new UploadSpec(
                object.bucketClass(),
                object.objectKey(),
                object.contentType(),
                object.sizeBytes(),
                object.sha256(),
                renewed.intent().expiresAt()));
    LOG.atInfo()
        .addKeyValue("operation", "refresh_upload_intent")
        .log("upload intent {} refreshed for media {}", renewed.intent().id(), object.id());
    return new UploadIntentResult(
        object.id(), renewed.intent().id(), target, renewed.intent().expiresAt());
  }

  private Renewed renew(UUID intentId, Caller caller) {
    var intent = media.lockIntent(intentId).orElseThrow(IntentNotFoundException::new);
    if (!intent.requestedByRef().equals(caller.accountRef())) {
      throw new IntentNotFoundException();
    }
    var object = media.findMedia(intent.mediaId()).orElseThrow(IntentNotFoundException::new);
    if (object.status() != MediaStatus.PENDING
        || intent.status() != ec.gob.sumak.media.domain.IntentStatus.ISSUED) {
      LOG.atWarn()
          .addKeyValue("operation", "refresh_upload_intent")
          .addKeyValue("error_code", "INTENT_NOT_ACTIVE")
          .log("intent {} cannot be refreshed in state {}", intentId, intent.status());
      throw new IntentNotActiveException();
    }
    var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    var renewed = intent.refreshed(now, now.plus(ttl));
    media.saveIntent(renewed);
    return new Renewed(object, renewed);
  }

  private record Renewed(
      ec.gob.sumak.media.domain.MediaObject object,
      ec.gob.sumak.media.domain.UploadIntent intent) {}
}
