package ec.gob.sumak.media.application.port;

import java.time.Instant;
import java.util.Optional;

/**
 * Port to the object store. No vendor type crosses it: the upload target is opaque to the core. An
 * implementation (S3 or a local fake) belongs to a later slice.
 */
public interface StorageGateway {

  /** What the store is allowed to accept for one upload. */
  record UploadSpec(
      String bucketClass,
      String objectKey,
      String contentType,
      long sizeBytes,
      String sha256,
      Instant expiresAt) {}

  /** Opaque, short-lived target the client uploads to. It never appears in a log or a store. */
  record UploadTarget(String value) {
    @Override
    public String toString() {
      return "UploadTarget[redacted]";
    }
  }

  /** What the store holds for an object: size, digest and type are those of the stored bytes. */
  record StoredObject(long sizeBytes, String sha256, String contentType, String objectVersion) {}

  /**
   * @throws StorageUnavailableException if the store cannot answer
   */
  UploadTarget issueUploadTarget(UploadSpec spec);

  /**
   * @return empty when the object does not exist
   * @throws StorageUnavailableException if the store cannot answer
   */
  Optional<StoredObject> inspect(String bucketClass, String objectKey);
}
