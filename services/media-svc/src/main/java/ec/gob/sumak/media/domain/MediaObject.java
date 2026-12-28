package ec.gob.sumak.media.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * A stored file of a business resource. Immutable: every transition returns the next version of the
 * object. The life cycle is PENDING, UPLOADED, QUARANTINED, then READY or REJECTED, then DELETED.
 * It holds no URL or signature. {@code capture} is internal EXIF data, redacted in logs and never
 * part of {@link #publicCopy()}.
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
    long version,
    CaptureMetadata capture) {
  private static final Pattern SHA_256 = Pattern.compile("[0-9a-f]{64}");
  public static final String PRIVATE_BUCKET = "PRIVATE";

  /** Same object without capture metadata. */
  public MediaObject(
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
    this(
        id,
        ownerRef,
        resourceKind,
        objectKey,
        bucketClass,
        objectVersion,
        contentType,
        sizeBytes,
        sha256,
        status,
        classification,
        approvedAt,
        createdAt,
        version,
        null);
  }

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
        1,
        null);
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

  /** Keeps the EXIF capture data in the internal record; it does not change the status. */
  public MediaObject withCapture(CaptureMetadata metadata) {
    return new MediaObject(
        id,
        ownerRef,
        resourceKind,
        objectKey,
        bucketClass,
        objectVersion,
        contentType,
        sizeBytes,
        sha256,
        status,
        classification,
        approvedAt,
        createdAt,
        version,
        metadata);
  }

  /** An upload that never happened: only a pending object can expire, and it is deleted. */
  public MediaObject expired() {
    return move(MediaStatus.DELETED, objectVersion, approvedAt, MediaStatus.PENDING);
  }

  /**
   * The only view that may leave the service. It never carries the capture date or coordinates.
   *
   * @throws InvalidTransitionException unless the object is READY
   */
  public PublicMediaCopy publicCopy() {
    if (status != MediaStatus.READY) {
      throw new InvalidTransitionException(status.name(), "PUBLIC_COPY");
    }
    return new PublicMediaCopy(
        id, resourceKind, contentType, sizeBytes, sha256, classification, version);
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
            version + 1,
            capture);
      }
    }
    throw new InvalidTransitionException(status.name(), next.name());
  }
}
