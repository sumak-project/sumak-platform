package ec.gob.sumak.media.domain;

import java.util.Objects;
import java.util.regex.Pattern;

/** A derived copy of a media object (thumbnail, optimized, publication copy). */
public record MediaVariant(
    String kind, String objectKey, String sha256, long sizeBytes, String contentType) {
  private static final Pattern SHA_256 = Pattern.compile("[0-9a-f]{64}");

  public MediaVariant {
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(objectKey, "objectKey");
    Objects.requireNonNull(contentType, "contentType");
    if (kind.isBlank() || objectKey.isBlank()) {
      throw new IllegalArgumentException("variant kind and key must not be blank");
    }
    if (!SHA_256.matcher(sha256 == null ? "" : sha256).matches()) {
      throw new IllegalArgumentException("sha256 must be 64 lowercase hex characters");
    }
    if (sizeBytes < 0) {
      throw new IllegalArgumentException("size must not be negative");
    }
  }
}
