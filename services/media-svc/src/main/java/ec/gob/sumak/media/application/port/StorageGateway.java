package ec.gob.sumak.media.application.port;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/**
 * Port to the object store. No vendor type crosses it: upload and download targets are opaque to
 * the core. Implementations: the S3 adapter (when buckets are configured) and a refuse-all default.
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

  /**
   * Opaque, short-lived target the client uploads to, with the signed headers it must send. It
   * never appears in a log or a store.
   */
  record UploadTarget(String value, Map<String, String> headers) {
    public UploadTarget {
      headers = headers == null ? Map.of() : Map.copyOf(headers);
    }

    public UploadTarget(String value) {
      this(value, Map.of());
    }

    @Override
    public String toString() {
      return "UploadTarget[redacted]";
    }
  }

  /** Opaque, short-lived target the client downloads from. It never appears in a log or a store. */
  record DownloadTarget(String value) {
    @Override
    public String toString() {
      return "DownloadTarget[redacted]";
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

  /**
   * @throws StorageUnavailableException if the store cannot answer
   */
  DownloadTarget issueDownloadTarget(String bucketClass, String objectKey, Instant expiresAt);

  /**
   * Removes an object that was never confirmed (orphan). Absent objects are not an error.
   *
   * @throws StorageUnavailableException if the store cannot answer
   */
  void abort(String bucketClass, String objectKey);
}
