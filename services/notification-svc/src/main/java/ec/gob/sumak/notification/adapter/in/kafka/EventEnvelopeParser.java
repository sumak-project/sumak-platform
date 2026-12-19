package ec.gob.sumak.notification.adapter.in.kafka;

import ec.gob.sumak.notification.application.DomainEvent;
import ec.gob.sumak.notification.application.EventNotificationMapper;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads the three shapes found on the subscribed topics and builds the application event: the
 * standard envelope ({@code eventId, eventType, aggregateRef, occurredAt, payload}) of identity and
 * citizen-profile, the flat {@code ConfigurationRulePublished} payload of config-svc and the flat
 * {@code IncidentStatusChanged} fact of incident-svc ({@code contracts/events/incident-v1}). The
 * flat shapes carry no {@code eventType}: they are recognized by {@code ruleCode} and {@code
 * incidentRef}. Only scalar payload fields are copied. Error messages name the field, never its
 * value.
 */
final class EventEnvelopeParser {
  private static final JsonMapper MAPPER = JsonMapper.builder().build();

  private static final Set<String> INCIDENT_STATUSES = Set.of("ACCEPTED", "REJECTED");

  private EventEnvelopeParser() {}

  /** {@code event} is empty when the record carries an event type this service does not map. */
  record Parsed(String eventType, Optional<DomainEvent> event) {}

  static Parsed parse(byte[] raw) throws MalformedEventException {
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
      throw new MalformedEventException("envelope is not a JSON object");
    }
    boolean flatConfig = !root.has("eventType") && root.has("ruleCode");
    boolean flatIncident = !root.has("eventType") && !flatConfig && root.has("incidentRef");
    String eventType;
    if (flatConfig) {
      eventType = EventNotificationMapper.CONFIG_RULE_PUBLISHED;
    } else if (flatIncident) {
      requireIncidentFields(root);
      eventType = EventNotificationMapper.INCIDENT_STATUS_CHANGED;
    } else {
      eventType = text(root, "eventType");
    }
    boolean flat = flatConfig || flatIncident;
    if (!EventNotificationMapper.SUPPORTED.contains(eventType)) {
      return new Parsed(eventType, Optional.empty());
    }
    try {
      JsonNode payloadNode = flat ? root : root.get("payload");
      if (payloadNode == null || !payloadNode.isObject()) {
        throw new MalformedEventException("payload is missing");
      }
      UUID eventId = UUID.fromString(text(root, "eventId"));
      Instant occurredAt = Instant.parse(text(root, "occurredAt"));
      UUID aggregateRef = UUID.fromString(text(root, flat ? "aggregateId" : "aggregateRef"));
      var payload = new LinkedHashMap<String, String>();
      for (var field : payloadNode.properties()) {
        JsonNode value = field.getValue();
        if (value.isString() || value.isNumber() || value.isBoolean()) {
          payload.put(field.getKey(), value.asString());
        }
      }
      return new Parsed(
          eventType,
          Optional.of(new DomainEvent(eventId, eventType, occurredAt, aggregateRef, payload)));
    } catch (IllegalArgumentException | DateTimeParseException invalid) {
      throw new MalformedEventException("a field has an invalid format");
    }
  }

  /** Required fields of the contract that the generic reading below does not already check. */
  private static void requireIncidentFields(JsonNode root) throws MalformedEventException {
    for (String field : new String[] {"incidentRef", "recipientRef"}) {
      try {
        UUID.fromString(text(root, field));
      } catch (IllegalArgumentException invalid) {
        throw new MalformedEventException("field " + field + " is not a UUID");
      }
    }
    JsonNode version = root.get("aggregateVersion");
    if (version == null || !version.isIntegralNumber() || version.asLong() < 1) {
      throw new MalformedEventException("field aggregateVersion is missing or not positive");
    }
    if (!INCIDENT_STATUSES.contains(text(root, "status"))) {
      throw new MalformedEventException("field status is not a known incident status");
    }
  }

  private static String text(JsonNode node, String field) throws MalformedEventException {
    JsonNode value = node.get(field);
    if (value == null || !value.isString() || value.asString().isBlank()) {
      throw new MalformedEventException("field " + field + " is missing or not a string");
    }
    return value.asString();
  }

  /** Visible for tests: the raw payload map as the mapper receives it. */
  static Map<String, String> payloadOf(DomainEvent event) {
    return event.payload();
  }
}
