package ec.gob.sumak.geo.application;

import ec.gob.sumak.geo.domain.LocationDecision;
import java.time.Instant;
import java.util.UUID;

/**
 * Builds the {@code geo-v1.asyncapi.yaml} payloads. Every value is a UUID, number, instant or enum
 * name, so no JSON escaping is needed; no coordinate is ever available here.
 */
public final class ValidationEvents {
  public static final String VALIDATED = "LocationValidated";
  public static final String REJECTED = "LocationRejected";
  private static final String AGGREGATE_TYPE = "incident_location";

  private ValidationEvents() {}

  public static OutboxEvent of(
      IncidentReport report, LocationDecision decision, UUID eventId, Instant occurredAt) {
    String type;
    String detail;
    switch (decision) {
      case LocationDecision.Validated validated -> {
        type = VALIDATED;
        detail =
            "\"parishRef\":\"%s\",\"territoryVersion\":%d"
                .formatted(validated.parish().ref(), validated.parish().territoryVersion());
      }
      case LocationDecision.Rejected rejected -> {
        type = REJECTED;
        detail = "\"reasonCode\":\"%s\"".formatted(rejected.reason().name());
      }
    }
    String envelope =
        ("{\"eventId\":\"%s\",\"occurredAt\":\"%s\",\"aggregateId\":\"%s\","
                + "\"aggregateVersion\":%d,\"incidentRef\":\"%s\",%s}")
            .formatted(
                eventId,
                occurredAt,
                report.incidentRef(),
                report.aggregateVersion(),
                report.incidentRef(),
                detail);
    return new OutboxEvent(
        eventId,
        AGGREGATE_TYPE,
        report.incidentRef(),
        report.aggregateVersion(),
        type,
        1,
        envelope,
        occurredAt);
  }
}
