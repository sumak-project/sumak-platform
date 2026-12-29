package ec.gob.sumak.media.application;

import ec.gob.sumak.media.application.port.Caller;
import ec.gob.sumak.media.application.port.CommandLog;
import ec.gob.sumak.media.application.port.MediaRepository;
import ec.gob.sumak.media.application.port.StorageGateway;
import ec.gob.sumak.media.application.port.StorageGateway.UploadSpec;
import ec.gob.sumak.media.application.port.UnitOfWork;
import ec.gob.sumak.media.domain.MediaObject;
import ec.gob.sumak.media.domain.ResourceKind;
import ec.gob.sumak.media.domain.UploadIntent;
import java.time.Clock;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Authorizes one upload. The media object, its intent and the idempotency record commit in one
 * transaction; the opaque upload target is issued by the storage port after the commit and is never
 * stored or logged. A replay of the same command returns the same intent with a fresh target.
 */
public final class CreateUploadIntentService {
  static final String OPERATION = "CreateUploadIntent";
  private static final Logger LOG = LoggerFactory.getLogger(CreateUploadIntentService.class);

  private final MediaRepository media;
  private final CommandLog commands;
  private final StorageGateway storage;
  private final UnitOfWork unitOfWork;
  private final Clock clock;
  private final UploadPolicy policy;
  private final Duration ttl;

  public CreateUploadIntentService(
      MediaRepository media,
      CommandLog commands,
      StorageGateway storage,
      UnitOfWork unitOfWork,
      Clock clock,
      UploadPolicy policy,
      Duration ttl) {
    this.media = media;
    this.commands = commands;
    this.storage = storage;
    this.unitOfWork = unitOfWork;
    this.clock = clock;
    this.policy = policy;
    this.ttl = ttl;
  }

  /** {@code caller} must already be an authenticated institutional caller. */
  public UploadIntentResult create(CreateUploadIntentCommand command, Caller caller) {
    AuthorizeMediaAccessService.requireUploadRole(caller, command.resourceKind());
    var stored = unitOfWork.execute(() -> persist(command, caller));
    var spec =
        new UploadSpec(
            stored.media().bucketClass(),
            stored.media().objectKey(),
            stored.media().contentType(),
            stored.media().sizeBytes(),
            stored.media().sha256(),
            stored.intent().expiresAt());
    var target = storage.issueUploadTarget(spec);
    LOG.atInfo()
        .addKeyValue("operation", "create_upload_intent")
        .log(
            "upload intent {} issued for media {} ({})",
            stored.intent().id(),
            stored.media().id(),
            stored.media().resourceKind());
    return new UploadIntentResult(
        stored.media().id(), stored.intent().id(), target, stored.intent().expiresAt());
  }

  private Stored persist(CreateUploadIntentCommand command, Caller caller) {
    var actor = caller.accountRef();
    var digest = digest(command);
    var prior = commands.find(actor, OPERATION, command.commandId());
    if (prior.isPresent()) {
      return replay(prior.get(), digest, command);
    }
    policy.validate(command.resourceKind(), command.contentType(), command.sizeBytes());
    var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    var mediaId = UUID.randomUUID();
    var object =
        MediaObject.pending(
            mediaId,
            actor,
            command.resourceKind(),
            objectKey(command.resourceKind(), mediaId),
            command.contentType().toLowerCase(Locale.ROOT),
            command.sizeBytes(),
            command.sha256(),
            now);
    var intent =
        UploadIntent.issue(
            UUID.randomUUID(),
            mediaId,
            actor,
            command.sizeBytes(),
            object.contentType(),
            command.sha256(),
            now.plus(ttl),
            now);
    media.insert(object, intent);
    if (!commands.record(
        actor, OPERATION, command.commandId(), new CommandLog.Entry(digest, intent.id(), null))) {
      throw new IdempotencyConflictException();
    }
    return new Stored(object, intent);
  }

  private Stored replay(CommandLog.Entry entry, String digest, CreateUploadIntentCommand command) {
    if (!entry.requestDigest().equals(digest)) {
      throw new IdempotencyConflictException();
    }
    var intent = media.findIntent(entry.intentRef()).orElseThrow(IntentNotFoundException::new);
    if (intent.status() != ec.gob.sumak.media.domain.IntentStatus.ISSUED
        || intent.isExpiredAt(clock.instant())) {
      throw new IntentNotActiveException();
    }
    var object = media.findMedia(intent.mediaId()).orElseThrow(IntentNotFoundException::new);
    LOG.atInfo()
        .addKeyValue("operation", "create_upload_intent")
        .log("command {} replayed for intent {}", command.commandId(), intent.id());
    return new Stored(object, intent);
  }

  /** No personal data in the key: kind and the random media id only. */
  private static String objectKey(ResourceKind kind, UUID mediaId) {
    return kind.name().toLowerCase(Locale.ROOT) + "/" + mediaId;
  }

  private static String digest(CreateUploadIntentCommand command) {
    return Digests.of(
        command.resourceKind()
            + "|"
            + command.contentType().toLowerCase(Locale.ROOT)
            + "|"
            + command.sizeBytes()
            + "|"
            + command.sha256());
  }

  private record Stored(MediaObject media, UploadIntent intent) {}
}
