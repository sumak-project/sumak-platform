package ec.gob.sumak.geo.adapter.in.kafka;

import ec.gob.sumak.geo.application.IncidentReport;
import ec.gob.sumak.geo.domain.GeoPoint;
import ec.gob.sumak.messaging.ConsumedRecords;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Reads {@code IncidentReported}. Parser failures are swallowed: they could echo the point. */
final class IncidentReportedParser {
  private static final JsonMapper MAPPER = JsonMapper.builder().build();
  private static final int MAX_CATEGORY = 40;

  private IncidentReportedParser() {}

  static IncidentReport parse(byte[] raw) throws MalformedEventException {
    if (raw == null || raw.length == 0) {
      throw new MalformedEventException("empty record");
    }
    JsonNode root;
    try {
      root = MAPPER.readTree(raw);
    } catch (JacksonException notJson) {
      throw new MalformedEventException("not valid JSON");
    }
    if (root == null || !root.isObject()) {
      throw new MalformedEventException("event is not a JSON object");
    }
    UUID eventId = uuid(root, "eventId");
    UUID incidentRef = uuid(root, "incidentRef");
    if (!incidentRef.equals(uuid(root, "aggregateId"))) {
      throw new MalformedEventException("aggregateId and incidentRef differ");
    }
    try {
      Instant.parse(text(root, "occurredAt"));
    } catch (DateTimeParseException invalid) {
      throw new MalformedEventException("field occurredAt is invalid");
    }
    JsonNode version = root.get("aggregateVersion");
    if (version == null
        || !version.isIntegralNumber()
        || !version.canConvertToLong()
        || version.asLong() < 1) {
      throw new MalformedEventException("field aggregateVersion is invalid");
    }
    if (text(root, "category").length() > MAX_CATEGORY) {
      throw new MalformedEventException("field category is too long");
    }
    JsonNode location = root.get("location");
    if (location == null || !location.isObject()) {
      throw new MalformedEventException("field location is missing");
    }
    GeoPoint point;
    try {
      point =
          new GeoPoint(
              number(location, "latitude"),
              number(location, "longitude"),
              number(location, "accuracyMeters"));
    } catch (IllegalArgumentException outOfRange) {
      throw new MalformedEventException("field location is out of range");
    }
    return new IncidentReport(
        eventId, incidentRef, version.asLong(), point, ConsumedRecords.sha256(raw));
  }

  private static UUID uuid(JsonNode node, String field) throws MalformedEventException {
    String value = text(node, field);
    try {
      return UUID.fromString(value);
    } catch (IllegalArgumentException invalid) {
      throw new MalformedEventException("field " + field + " is not a UUID");
    }
  }

  private static String text(JsonNode node, String field) throws MalformedEventException {
    JsonNode value = node.get(field);
    if (value == null || !value.isString() || value.asString().isBlank()) {
      throw new MalformedEventException("field " + field + " is missing or not a string");
    }
    return value.asString();
  }

  private static double number(JsonNode node, String field) throws MalformedEventException {
    JsonNode value = node.get(field);
    if (value == null || !value.isNumber()) {
      throw new MalformedEventException("field location." + field + " is not a number");
    }
    return value.asDouble();
  }
}
