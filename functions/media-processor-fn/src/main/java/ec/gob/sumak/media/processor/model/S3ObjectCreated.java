package ec.gob.sumak.media.processor.model;

import java.util.Objects;

public record S3ObjectCreated(String bucket, String key, String objectVersion, String eventId) {

  public S3ObjectCreated {
    requireText(bucket, "bucket");
    requireText(key, "key");
    requireText(objectVersion, "objectVersion");
    requireText(eventId, "eventId");
  }

  public String deduplicationId() {
    return String.join(":", bucket, key, objectVersion, eventId);
  }

  private static void requireText(String value, String field) {
    if (Objects.requireNonNull(value, field).isBlank()) {
      throw new IllegalArgumentException(field + " must not be blank");
    }
  }
}
