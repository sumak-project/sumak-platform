package ec.gob.sumak.media.processor.model;

import java.util.Objects;

public record ProcessMediaTask(
    String taskId,
    int schemaVersion,
    int attempt,
    String mediaId,
    String bucket,
    String key,
    String objectVersion,
    String expectedSha256,
    long maximumSize,
    String expectedContentType) {

  public ProcessMediaTask {
    requireText(taskId, "taskId");
    if (schemaVersion != 1) {
      throw new IllegalArgumentException("Only schemaVersion 1 is supported");
    }
    if (attempt < 1) {
      throw new IllegalArgumentException("attempt must be positive");
    }
    requireText(mediaId, "mediaId");
    requireText(bucket, "bucket");
    requireText(key, "key");
    requireText(objectVersion, "objectVersion");
    requireText(expectedSha256, "expectedSha256");
    if (maximumSize < 1) {
      throw new IllegalArgumentException("maximumSize must be positive");
    }
    requireText(expectedContentType, "expectedContentType");
  }

  private static void requireText(String value, String field) {
    if (Objects.requireNonNull(value, field).isBlank()) {
      throw new IllegalArgumentException(field + " must not be blank");
    }
  }
}
