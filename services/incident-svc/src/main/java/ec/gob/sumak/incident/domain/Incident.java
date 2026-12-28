package ec.gob.sumak.incident.domain;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * An incident without its location. {@code workRef}, {@code parishRef} and {@code reasonCode} are
 * null when absent.
 */
public record Incident(
    UUID id,
    UUID reporterRef,
    UUID workRef,
    String category,
    String summary,
    String description,
    UUID parishRef,
    IncidentStatus status,
    String reasonCode,
    UUID clientOperationId,
    long version,
    Instant createdAt,
    Instant updatedAt,
    List<UUID> mediaIds) {

  public static final int MAX_CATEGORY = 40;
  public static final int MAX_SUMMARY = 240;
  public static final int MAX_DESCRIPTION = 4000;
  public static final int MAX_REASON_CODE = 40;
  public static final int MAX_MEDIA = 5;

  public Incident {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(reporterRef, "reporterRef");
    requireText(category, MAX_CATEGORY, "category");
    requireText(summary, MAX_SUMMARY, "summary");
    requireText(description, MAX_DESCRIPTION, "description");
    Objects.requireNonNull(status, "status");
    Objects.requireNonNull(clientOperationId, "clientOperationId");
    Objects.requireNonNull(createdAt, "createdAt");
    Objects.requireNonNull(updatedAt, "updatedAt");
    mediaIds = validMedia(mediaIds);
  }

  /** An incident without media references. */
  public Incident(
      UUID id,
      UUID reporterRef,
      UUID workRef,
      String category,
      String summary,
      String description,
      UUID parishRef,
      IncidentStatus status,
      String reasonCode,
      UUID clientOperationId,
      long version,
      Instant createdAt,
      Instant updatedAt) {
    this(
        id,
        reporterRef,
        workRef,
        category,
        summary,
        description,
        parishRef,
        status,
        reasonCode,
        clientOperationId,
        version,
        createdAt,
        updatedAt,
        List.of());
  }

  /** At most {@value #MAX_MEDIA} distinct, non-null references; the copy is immutable. */
  private static List<UUID> validMedia(List<UUID> media) {
    if (media == null) {
      return List.of();
    }
    if (media.size() > MAX_MEDIA) {
      throw new IllegalArgumentException("at most " + MAX_MEDIA + " media references");
    }
    var seen = new HashSet<UUID>();
    for (UUID id : media) {
      if (id == null) {
        throw new IllegalArgumentException("media reference must not be null");
      }
      if (!seen.add(id)) {
        throw new IllegalArgumentException("duplicate media reference");
      }
    }
    return List.copyOf(media);
  }

  /** The same incident with other media references. */
  public Incident withMediaIds(List<UUID> media) {
    return new Incident(
        id,
        reporterRef,
        workRef,
        category,
        summary,
        description,
        parishRef,
        status,
        reasonCode,
        clientOperationId,
        version,
        createdAt,
        updatedAt,
        media);
  }

  /** The location was accepted: VALIDATING to PENDING. */
  public Incident accept(UUID parish, Instant at) {
    Objects.requireNonNull(parish, "parishRef");
    return decided(IncidentStatus.PENDING, parish, null, at);
  }

  /** The location was rejected: VALIDATING to the terminal REJECTED. */
  public Incident reject(String reason, Instant at) {
    requireText(reason, MAX_REASON_CODE, "reasonCode");
    return decided(IncidentStatus.REJECTED, null, reason, at);
  }

  private Incident decided(IncidentStatus next, UUID parish, String reason, Instant at) {
    if (status != IncidentStatus.VALIDATING) {
      throw new IllegalStateException("only a validating incident can be decided");
    }
    return new Incident(
        id,
        reporterRef,
        workRef,
        category,
        summary,
        description,
        parish,
        next,
        reason,
        clientOperationId,
        version + 1,
        createdAt,
        at,
        mediaIds);
  }

  private static void requireText(String value, int max, String field) {
    if (value == null || value.isBlank() || value.codePointCount(0, value.length()) > max) {
      throw new IllegalArgumentException(field + " must have between 1 and " + max + " characters");
    }
  }

  /** Free text and account references stay out of logs. */
  @Override
  public String toString() {
    return "Incident[id=" + id + ", status=" + status + ", version=" + version + "]";
  }
}
