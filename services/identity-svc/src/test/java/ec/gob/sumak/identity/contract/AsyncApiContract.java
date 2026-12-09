package ec.gob.sumak.identity.contract;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Test-side view of the AsyncAPI package (SCRUM-227): the verbatim JSON schemas and the Kafka
 * channel addresses under {@code src/test/resources/contracts/asyncapi}. The validator implements
 * only the draft-07 keywords those schemas use and fails on any other keyword, so an unsupported
 * rule can never pass silently.
 */
public final class AsyncApiContract {
  private static final String ROOT = "/contracts/asyncapi/";
  private static final List<String> SUPPORTED =
      List.of(
          "$schema",
          "$id",
          "$ref",
          "type",
          "const",
          "enum",
          "format",
          "pattern",
          "minLength",
          "maxLength",
          "properties",
          "required",
          "additionalProperties",
          "definitions");
  private static final JsonMapper MAPPER = JsonMapper.builder().build();

  private AsyncApiContract() {}

  /**
   * Address template of the channel that carries the event, e.g. {@code {environment}.sumak...}.
   */
  public static String channelAddress(String eventType) {
    return resource("kafka.asyncapi.json")
        .path("channels")
        .path(eventType)
        .path("address")
        .asString();
  }

  /**
   * Violations of the stored event JSON against the schema of {@code eventType}; empty if valid.
   */
  public static List<String> violations(String eventType, String json) {
    var schema = resource("schemas/events/" + eventType + ".schema.json");
    var found = new ArrayList<String>();
    validate(schema, schema, MAPPER.readTree(json), "$", found);
    return found;
  }

  private static JsonNode resource(String path) {
    try (var stream = AsyncApiContract.class.getResourceAsStream(ROOT + path)) {
      if (stream == null) {
        throw new IllegalStateException("missing contract resource " + path);
      }
      return MAPPER.readTree(stream);
    } catch (IOException failure) {
      throw new UncheckedIOException(failure);
    }
  }

  private static void validate(
      JsonNode root, JsonNode schema, JsonNode value, String path, List<String> found) {
    schema
        .propertyNames()
        .forEach(
            keyword -> {
              if (!SUPPORTED.contains(keyword)) {
                throw new IllegalStateException("unsupported schema keyword " + keyword);
              }
            });
    if (schema.has("$ref")) {
      var name = schema.get("$ref").asString().substring("#/definitions/".length());
      validate(root, root.path("definitions").path(name), value, path, found);
      return;
    }
    switch (schema.path("type").asString("")) {
      case "object" -> {
        if (!value.isObject()) {
          found.add(path + " is not an object");
          return;
        }
        objectRules(root, schema, value, path, found);
      }
      case "string" -> {
        if (!value.isString()) {
          found.add(path + " is not a string");
          return;
        }
        stringRules(schema, value.asString(), path, found);
      }
      default -> {}
    }
    if (schema.has("const") && !schema.get("const").equals(value)) {
      found.add(path + " is not the constant " + schema.get("const"));
    }
    if (schema.has("enum") && !contains(schema.get("enum"), value)) {
      found.add(path + " is not one of " + schema.get("enum"));
    }
  }

  private static void objectRules(
      JsonNode root, JsonNode schema, JsonNode value, String path, List<String> found) {
    schema
        .path("required")
        .forEach(
            name -> {
              if (!value.has(name.asString())) {
                found.add(path + "." + name.asString() + " is required");
              }
            });
    value
        .propertyNames()
        .forEach(
            name -> {
              var declared = schema.path("properties").get(name);
              if (declared == null) {
                if (schema.path("additionalProperties").isBoolean()
                    && !schema.get("additionalProperties").asBoolean()) {
                  found.add(path + "." + name + " is not declared");
                }
                return;
              }
              validate(root, declared, value.get(name), path + "." + name, found);
            });
  }

  private static void stringRules(JsonNode schema, String text, String path, List<String> found) {
    if (schema.has("minLength") && text.length() < schema.get("minLength").asInt()) {
      found.add(path + " is too short");
    }
    if (schema.has("maxLength") && text.length() > schema.get("maxLength").asInt()) {
      found.add(path + " is too long");
    }
    if (schema.has("pattern")
        && !Pattern.compile(schema.get("pattern").asString()).matcher(text).find()) {
      found.add(path + " does not match " + schema.get("pattern").asString());
    }
    switch (schema.path("format").asString("")) {
      case "uuid" -> {
        if (!text.equals(text.toLowerCase()) || !isUuid(text)) {
          found.add(path + " is not a lowercase uuid");
        }
      }
      case "date-time" -> {
        try {
          OffsetDateTime.parse(text);
        } catch (DateTimeParseException invalid) {
          found.add(path + " is not a date-time");
        }
      }
      default -> {}
    }
  }

  private static boolean isUuid(String text) {
    try {
      return UUID.fromString(text).toString().equals(text);
    } catch (IllegalArgumentException invalid) {
      return false;
    }
  }

  private static boolean contains(JsonNode allowed, JsonNode value) {
    for (var item : allowed) {
      if (item.equals(value)) {
        return true;
      }
    }
    return false;
  }
}
