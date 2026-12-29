package ec.gob.sumak.media.application;

import ec.gob.sumak.media.application.port.CommandLog;
import ec.gob.sumak.media.application.port.MediaRepository;
import ec.gob.sumak.media.domain.IntentStatus;
import ec.gob.sumak.media.domain.MediaObject;
import ec.gob.sumak.media.domain.MediaVariant;
import ec.gob.sumak.media.domain.UploadIntent;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Test double of the repository and the command log. */
final class InMemoryMedia implements MediaRepository, CommandLog {
  final Map<UUID, MediaObject> media = new HashMap<>();
  final Map<UUID, UploadIntent> intents = new HashMap<>();
  final Map<String, Entry> commands = new HashMap<>();
  final Map<UUID, List<MediaVariant>> variants = new HashMap<>();

  @Override
  public void insert(MediaObject object, UploadIntent intent) {
    media.put(object.id(), object);
    intents.put(intent.id(), intent);
  }

  @Override
  public Optional<UploadIntent> findIntent(UUID intentId) {
    return Optional.ofNullable(intents.get(intentId));
  }

  @Override
  public Optional<MediaObject> findMedia(UUID mediaId) {
    return Optional.ofNullable(media.get(mediaId));
  }

  @Override
  public Optional<UploadIntent> lockIntent(UUID intentId) {
    return findIntent(intentId);
  }

  @Override
  public void saveConfirmation(MediaObject object, UploadIntent intent) {
    media.put(object.id(), object);
    intents.put(intent.id(), intent);
  }

  @Override
  public Optional<Entry> find(UUID actorRef, String operation, UUID commandId) {
    return Optional.ofNullable(commands.get(actorRef + operation + commandId));
  }

  @Override
  public boolean record(UUID actorRef, String operation, UUID commandId, Entry entry) {
    return commands.putIfAbsent(actorRef + operation + commandId, entry) == null;
  }

  @Override
  public Optional<MediaObject> lockMedia(UUID mediaId) {
    return findMedia(mediaId);
  }

  @Override
  public void saveValidation(MediaObject object, List<MediaVariant> stored) {
    media.put(object.id(), object);
    variants.put(object.id(), List.copyOf(stored));
  }

  @Override
  public void saveIntent(UploadIntent intent) {
    intents.put(intent.id(), intent);
  }

  @Override
  public List<UploadIntent> lockExpiredIntents(Instant cutoff, int limit) {
    return new ArrayList<>(
        intents.values().stream()
            .filter(i -> i.status() == IntentStatus.ISSUED && !i.expiresAt().isAfter(cutoff))
            .limit(limit)
            .toList());
  }
}
