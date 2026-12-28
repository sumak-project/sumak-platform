package ec.gob.sumak.media.application.port;

import ec.gob.sumak.media.domain.MediaObject;
import ec.gob.sumak.media.domain.MediaVariant;
import ec.gob.sumak.media.domain.UploadIntent;
import java.time.Instant;
import java.util.List;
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

  /** Reads the media object and locks its row until the transaction ends. */
  Optional<MediaObject> lockMedia(UUID mediaId);

  /**
   * Stores the outcome of the validation: status, approval time, capture metadata and the derived
   * variants. The media row was locked by this transaction.
   */
  void saveValidation(MediaObject media, List<MediaVariant> variants);

  /** Stores a changed intent (a renewed expiry); the row was locked by this transaction. */
  void saveIntent(UploadIntent intent);

  /**
   * Locks up to {@code limit} issued intents whose expiry is at or before {@code cutoff}, skipping
   * rows another worker holds.
   */
  List<UploadIntent> lockExpiredIntents(Instant cutoff, int limit);
}
