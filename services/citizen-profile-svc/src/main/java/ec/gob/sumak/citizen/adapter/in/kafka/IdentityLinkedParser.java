package ec.gob.sumak.citizen.adapter.in.kafka;

import ec.gob.sumak.citizen.application.IdentityLinkedEvent;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads the contract envelope (kafka.asyncapi.json, ADR-0011) and builds the application event. The
 * digest is the SHA-256 of the raw bytes, so the same event id with other bytes is detected by the
 * inbox. Error messages name the field, never its value.
 */
final class IdentityLinkedParser {
  static final String EVENT_TYPE = "IdentityLinked";
  private static final JsonMapper MAPPER = JsonMapper.builder().build();

  private IdentityLinkedParser() {}

  /** {@code event} is empty when the shared topic carries another identity fact (skipped). */
  record Parsed(String eventType, Optional<IdentityLinkedEvent> event) {}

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
    String eventType = text(root, "eventType");
    if (!EVENT_TYPE.equals(eventType)) {
      return new Parsed(eventType, Optional.empty());
    }
    JsonNode payload = root.get("payload");
    if (payload == null || !payload.isObject()) {
      throw new MalformedEventException("payload is missing");
    }
    try {
      UUID eventId = UUID.fromString(text(root, "eventId"));
      UUID aggregateRef = UUID.fromString(text(root, "aggregateRef"));
      UUID accountRef = UUID.fromString(text(payload, "accountRef"));
      if (!aggregateRef.equals(accountRef)) {
        throw new MalformedEventException("aggregateRef and accountRef differ");
      }
      long aggregateVersion = Long.parseLong(text(root, "aggregateVersion"));
      var event =
          new IdentityLinkedEvent(
              eventId,
              accountRef,
              text(payload, "channel"),
              text(payload, "status"),
              aggregateVersion,
              Instant.parse(text(root, "occurredAt")),
              sha256(raw));
      return new Parsed(eventType, Optional.of(event));
    } catch (IllegalArgumentException | java.time.format.DateTimeParseException invalid) {
      throw new MalformedEventException("a field has an invalid format");
    }
  }

  private static String text(JsonNode node, String field) throws MalformedEventException {
    JsonNode value = node.get(field);
    if (value == null || !value.isString() || value.asString().isBlank()) {
      throw new MalformedEventException("field " + field + " is missing or not a string");
    }
    return value.asString();
  }

  static String sha256(byte[] raw) {
    try {
      return HexFormat.of()
          .formatHex(MessageDigest.getInstance("SHA-256").digest(raw == null ? new byte[0] : raw));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 unavailable", impossible);
    }
  }
}
