package ec.gob.sumak.media.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * A stored file of a business resource. Immutable: every transition returns the next version of the
 * object. The life cycle is PENDING, UPLOADED, QUARANTINED, then READY or REJECTED, then DELETED.
 * It holds no URL or signature.
 */
public record MediaObject(
    UUID id,
    UUID ownerRef,
    ResourceKind resourceKind,
    String objectKey,
    String bucketClass,
    String objectVersion,
    String contentType,
    long sizeBytes,
    String sha256,
    MediaStatus status,
    Classification classification,
    Instant approvedAt,
    Instant createdAt,
    long version) {
  private static final Pattern SHA_256 = Pattern.compile("[0-9a-f]{64}");
  public static final String PRIVATE_BUCKET = "PRIVATE";

  public MediaObject {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(ownerRef, "ownerRef");
    Objects.requireNonNull(resourceKind, "resourceKind");
    Objects.requireNonNull(objectKey, "objectKey");
    Objects.requireNonNull(bucketClass, "bucketClass");
    Objects.requireNonNull(contentType, "contentType");
    Objects.requireNonNull(status, "status");
    Objects.requireNonNull(classification, "classification");
    Objects.requireNonNull(createdAt, "createdAt");
    if (sizeBytes < 0) {
      throw new IllegalArgumentException("size must not be negative");
    }
    if (!SHA_256.matcher(sha256 == null ? "" : sha256).matches()) {
      throw new IllegalArgumentException("sha256 must be 64 lowercase hex characters");
    }
    if (version < 1) {
      throw new IllegalArgumentException("version must be positive");
    }
  }

  /** Creates a media object that waits for its upload. */
  public static MediaObject pending(
      UUID id,
      UUID ownerRef,
      ResourceKind kind,
      String objectKey,
      String contentType,
      long sizeBytes,
      String sha256,
      Instant now) {
    return new MediaObject(
        id,
        ownerRef,
        kind,
        objectKey,
        PRIVATE_BUCKET,
        null,
        contentType,
        sizeBytes,
        sha256,
        MediaStatus.PENDING,
        Classification.PRIVATE,
        null,
        now,
        1);
  }

  public MediaObject uploaded() {
    return move(MediaStatus.UPLOADED, objectVersion, approvedAt, MediaStatus.PENDING);
  }

  public MediaObject quarantined(String storedObjectVersion) {
    return move(MediaStatus.QUARANTINED, storedObjectVersion, approvedAt, MediaStatus.UPLOADED);
  }

  public MediaObject accepted(Instant now) {
    return move(MediaStatus.READY, objectVersion, now, MediaStatus.QUARANTINED);
  }

  public MediaObject rejected() {
    return move(
        MediaStatus.REJECTED,
        objectVersion,
        approvedAt,
        MediaStatus.UPLOADED,
        MediaStatus.QUARANTINED);
  }

  public MediaObject deleted() {
    return move(
        MediaStatus.DELETED, objectVersion, approvedAt, MediaStatus.READY, MediaStatus.REJECTED);
  }

  private MediaObject move(
      MediaStatus next,
      String nextObjectVersion,
      Instant nextApprovedAt,
      MediaStatus... allowedFrom) {
    for (var allowed : allowedFrom) {
      if (status == allowed) {
        return new MediaObject(
            id,
            ownerRef,
            resourceKind,
            objectKey,
            bucketClass,
            nextObjectVersion,
            contentType,
            sizeBytes,
            sha256,
            next,
            classification,
            nextApprovedAt,
            createdAt,
            version + 1);
      }
    }
    throw new InvalidTransitionException(status.name(), next.name());
  }
}
