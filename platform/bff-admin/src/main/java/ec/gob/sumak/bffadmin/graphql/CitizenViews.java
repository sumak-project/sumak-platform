package ec.gob.sumak.bffadmin.graphql;

import com.google.protobuf.Timestamp;
import ec.gob.sumak.contracts.geo.v1.ListParishesResponse;
import ec.gob.sumak.contracts.incident.v1.IncidentStatus;
import ec.gob.sumak.contracts.incident.v1.MyIncidentsResponse;
import ec.gob.sumak.contracts.incident.v1.ReportIncidentResponse;
import java.time.Instant;
import java.util.List;

/**
 * Response types of the incident and geo contracts. A value the contract cannot represent fails the
 * field; nothing is invented.
 */
final class CitizenViews {
  private static final String STATUS_PREFIX = "INCIDENT_STATUS_";

  record ReportIncidentResult(String incidentId, String status, int version, Instant acceptedAt) {}

  record Incident(
      String incidentId,
      String category,
      String summary,
      String description,
      String status,
      String parishRef,
      String workRef,
      String reasonCode,
      int version,
      Instant createdAt,
      Instant updatedAt,
      List<String> mediaIds) {}

  record IncidentPage(List<Incident> items, String nextCursor) {}

  record Parish(String parishRef, String code, String name, int territoryVersion) {}

  private CitizenViews() {}

  static ReportIncidentResult accepted(ReportIncidentResponse source) {
    return new ReportIncidentResult(
        source.getIncidentRef(),
        status(source.getStatus()),
        Wire.version(source.getVersion()),
        source.hasAcceptedAt() ? Wire.instant(source.getAcceptedAt()) : null);
  }

  static Incident incident(ec.gob.sumak.contracts.incident.v1.Incident source) {
    return new Incident(
        source.getIncidentRef(),
        source.getCategory(),
        source.getSummary(),
        source.getDescription(),
        status(source.getStatus()),
        optional(source.getParishRef()),
        optional(source.getWorkRef()),
        optional(source.getReasonCode()),
        Wire.version(source.getVersion()),
        instant(source.hasCreatedAt(), source.getCreatedAt()),
        instant(source.hasUpdatedAt(), source.getUpdatedAt()),
        List.copyOf(source.getMediaIdsList()));
  }

  static IncidentPage page(MyIncidentsResponse source) {
    return new IncidentPage(
        source.getItemsList().stream().map(CitizenViews::incident).toList(),
        optional(source.getNextCursor()));
  }

  static List<Parish> parishes(ListParishesResponse source) {
    return source.getParishesList().stream()
        .map(
            parish ->
                new Parish(
                    parish.getParishRef(),
                    parish.getCode(),
                    parish.getName(),
                    Wire.version(parish.getTerritoryVersion())))
        .toList();
  }

  /** An unknown or unspecified status keeps a name that the GraphQL enum rejects. */
  private static String status(IncidentStatus status) {
    return status.name().substring(STATUS_PREFIX.length());
  }

  private static String optional(String value) {
    return value.isEmpty() ? null : value;
  }

  /** A missing time is not replaced by the epoch; the non-null field fails instead. */
  private static Instant instant(boolean present, Timestamp source) {
    return present ? Wire.instant(source) : null;
  }
}
