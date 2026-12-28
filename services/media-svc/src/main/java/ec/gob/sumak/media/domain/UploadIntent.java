package ec.gob.sumak.media.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Permission to upload one object: ISSUED, then CONFIRMED, EXPIRED or ABORTED. Immutable. The
 * temporary upload target is never part of it.
 */
public record UploadIntent(
    UUID id,
    UUID mediaId,
    UUID requestedByRef,
    long expectedSize,
    String expectedType,
    String expectedSha256,
    Instant expiresAt,
    IntentStatus status,
    Instant completedAt,
    long version) {
  private static final Pattern SHA_256 = Pattern.compile("[0-9a-f]{64}");

  public UploadIntent {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(mediaId, "mediaId");
    Objects.requireNonNull(requestedByRef, "requestedByRef");
    Objects.requireNonNull(expectedType, "expectedType");
    Objects.requireNonNull(expiresAt, "expiresAt");
    Objects.requireNonNull(status, "status");
    if (expectedSize <= 0) {
      throw new IllegalArgumentException("expected size must be positive");
    }
    if (!SHA_256.matcher(expectedSha256 == null ? "" : expectedSha256).matches()) {
      throw new IllegalArgumentException("sha256 must be 64 lowercase hex characters");
    }
    if (version < 1) {
      throw new IllegalArgumentException("version must be positive");
    }
  }

  public static UploadIntent issue(
      UUID id,
      UUID mediaId,
      UUID requestedByRef,
      long expectedSize,
      String expectedType,
      String expectedSha256,
      Instant expiresAt,
      Instant now) {
    Objects.requireNonNull(now, "now");
    return new UploadIntent(
        id,
        mediaId,
        requestedByRef,
        expectedSize,
        expectedType,
        expectedSha256,
        expiresAt,
        IntentStatus.ISSUED,
        null,
        1);
  }

  public boolean isExpiredAt(Instant now) {
    return !now.isBefore(expiresAt);
  }

  public UploadIntent confirmed(Instant now) {
    return close(IntentStatus.CONFIRMED, now);
  }

  /** Only an issued intent whose expiry has passed can expire. */
  public UploadIntent expired(Instant now) {
    if (!isExpiredAt(now)) {
      throw new InvalidTransitionException(status.name(), IntentStatus.EXPIRED.name());
    }
    return close(IntentStatus.EXPIRED, now);
  }

  public UploadIntent aborted(Instant now) {
    return close(IntentStatus.ABORTED, now);
  }

  /**
   * RF-MEDIA-03: the same intention gets a new expiry (and the caller a new target); an issued
   * intent can be renewed even after its expiry passed, a closed one cannot.
   */
  public UploadIntent refreshed(Instant now, Instant newExpiresAt) {
    if (status != IntentStatus.ISSUED) {
      throw new InvalidTransitionException(status.name(), "REFRESH");
    }
    if (!newExpiresAt.isAfter(now)) {
      throw new IllegalArgumentException("the new expiry must be after now");
    }
    return new UploadIntent(
        id,
        mediaId,
        requestedByRef,
        expectedSize,
        expectedType,
        expectedSha256,
        newExpiresAt,
        status,
        completedAt,
        version + 1);
  }

  private UploadIntent close(IntentStatus next, Instant now) {
    if (status != IntentStatus.ISSUED) {
      throw new InvalidTransitionException(status.name(), next.name());
    }
    return new UploadIntent(
        id,
        mediaId,
        requestedByRef,
        expectedSize,
        expectedType,
        expectedSha256,
        expiresAt,
        next,
        now,
        version + 1);
  }
}
