package ec.gob.sumak.incident.domain;

import java.time.Instant;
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
    Instant updatedAt) {

  public static final int MAX_CATEGORY = 40;
  public static final int MAX_SUMMARY = 240;
  public static final int MAX_DESCRIPTION = 4000;
  public static final int MAX_REASON_CODE = 40;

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
        at);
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
