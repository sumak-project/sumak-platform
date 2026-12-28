package ec.gob.sumak.media.application.port;

import ec.gob.sumak.media.domain.MediaObject;
import ec.gob.sumak.media.domain.UploadIntent;
import java.util.Optional;
import java.util.UUID;

/** Media objects and their upload intents. */
public interface MediaRepository {
  /** Stores a new media object together with its first intent. */
  void insert(MediaObject media, UploadIntent intent);

  Optional<UploadIntent> findIntent(UUID intentId);

  Optional<MediaObject> findMedia(UUID mediaId);

  /** Reads the intent and locks its row until the transaction ends. */
  Optional<UploadIntent> lockIntent(UUID intentId);

  /** Stores the state of both after a confirmation; the rows were locked by this transaction. */
  void saveConfirmation(MediaObject media, UploadIntent intent);
}
