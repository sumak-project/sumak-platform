package ec.gob.sumak.media.processor.model;

import java.util.Objects;

public record InspectedObject(
    String bucket, String key, String objectVersion, String sha256, long size, String contentType) {

  public InspectedObject {
    Objects.requireNonNull(bucket, "bucket");
    Objects.requireNonNull(key, "key");
    Objects.requireNonNull(objectVersion, "objectVersion");
    Objects.requireNonNull(sha256, "sha256");
    Objects.requireNonNull(contentType, "contentType");
    if (size < 0) {
      throw new IllegalArgumentException("size must not be negative");
    }
  }
}
