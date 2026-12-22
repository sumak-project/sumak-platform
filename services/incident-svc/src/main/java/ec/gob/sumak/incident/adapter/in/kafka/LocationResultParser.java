package ec.gob.sumak.incident.adapter.in.kafka;

import ec.gob.sumak.incident.application.LocationResult;
import ec.gob.sumak.messaging.ConsumedRecords;
import java.util.Set;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Parses the flat envelopes of contracts/events/geo-v1; the topic gives the event type. */
final class LocationResultParser {
  private static final JsonMapper MAPPER = JsonMapper.builder().build();
  private static final Set<String> REASONS = Set.of("OUTSIDE_TERRITORY", "INSUFFICIENT_ACCURACY");

  private LocationResultParser() {}

  /** Throws IllegalArgumentException, with no record content, when the envelope is invalid. */
  static LocationResult parse(String eventType, byte[] raw) {
    var root = read(raw);
    var incidentRef = uuid(root, "incidentRef");
    if (!incidentRef.equals(uuid(root, "aggregateId"))) {
      throw new IllegalArgumentException("aggregateId must be the incidentRef");
    }
    var version = root.path("aggregateVersion");
    if (!version.isIntegralNumber() || !version.canConvertToLong() || version.asLong() < 1) {
      throw new IllegalArgumentException("aggregateVersion is invalid");
    }
    UUID parish = null;
    String reason = null;
    if (LocationResult.VALIDATED.equals(eventType)) {
      parish = uuid(root, "parishRef");
    } else {
      reason = text(root, "reasonCode");
      if (!REASONS.contains(reason)) {
        throw new IllegalArgumentException("reasonCode is unknown");
      }
    }
    return new LocationResult(
        uuid(root, "eventId"),
        eventType,
        incidentRef,
        version.asLong(),
        parish,
        reason,
        ConsumedRecords.sha256(raw));
  }

  private static JsonNode read(byte[] raw) {
    if (raw == null || raw.length == 0) {
      throw new IllegalArgumentException("empty record");
    }
    try {
      var root = MAPPER.readTree(raw);
      if (root == null || !root.isObject()) {
        throw new IllegalArgumentException("envelope is not a JSON object");
      }
      return root;
    } catch (JacksonException notJson) {
      // No cause: the parser message may echo the record.
      throw new IllegalArgumentException("not valid JSON");
    }
  }

  private static UUID uuid(JsonNode root, String field) {
    return UUID.fromString(text(root, field));
  }

  private static String text(JsonNode root, String field) {
    var value = root.path(field);
    if (!value.isString() || value.asString().isBlank()) {
      throw new IllegalArgumentException("a required field is missing");
    }
    return value.asString();
  }
}
