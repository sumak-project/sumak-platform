package ec.gob.sumak.budget.query;

import ec.gob.sumak.messaging.ConsumedRecords;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads {@code BudgetPublished}. Failures name the field only: a parser message could echo data.
 */
public final class BudgetPublishedParser {
  private static final JsonMapper MAPPER = JsonMapper.builder().build();

  private BudgetPublishedParser() {}

  public static BudgetPublishedFact parse(byte[] raw) throws MalformedEventException {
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
    UUID budgetVersionRef = uuid(root, "budgetVersionRef");
    if (!budgetVersionRef.equals(uuid(root, "aggregateId"))) {
      throw new MalformedEventException("aggregateId and budgetVersionRef differ");
    }
    try {
      return new BudgetPublishedFact(
          uuid(root, "eventId"),
          instant(root, "occurredAt"),
          integer(root, "aggregateVersion"),
          budgetVersionRef,
          (int) Math.clamp(integer(root, "year"), Integer.MIN_VALUE, Integer.MAX_VALUE),
          integer(root, "publicationVersion"),
          instant(root, "asOf"),
          ConsumedRecords.sha256(raw));
    } catch (IllegalArgumentException outOfRange) {
      throw new MalformedEventException("a numeric field is out of range");
    }
  }

  private static String text(JsonNode node, String field) throws MalformedEventException {
    JsonNode value = node.get(field);
    if (value == null || !value.isString() || value.asString().isBlank()) {
      throw new MalformedEventException("field " + field + " is missing or not a string");
    }
    return value.asString();
  }

  private static UUID uuid(JsonNode node, String field) throws MalformedEventException {
    try {
      return UUID.fromString(text(node, field));
    } catch (IllegalArgumentException invalid) {
      throw new MalformedEventException("field " + field + " is not a UUID");
    }
  }

  private static Instant instant(JsonNode node, String field) throws MalformedEventException {
    try {
      return Instant.parse(text(node, field));
    } catch (DateTimeParseException invalid) {
      throw new MalformedEventException("field " + field + " is not a timestamp");
    }
  }

  private static long integer(JsonNode node, String field) throws MalformedEventException {
    JsonNode value = node.get(field);
    if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()) {
      throw new MalformedEventException("field " + field + " is not an integer");
    }
    return value.asLong();
  }
}
