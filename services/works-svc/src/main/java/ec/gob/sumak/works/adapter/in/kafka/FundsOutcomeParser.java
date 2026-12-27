package ec.gob.sumak.works.adapter.in.kafka;

import ec.gob.sumak.messaging.ConsumedRecords;
import ec.gob.sumak.works.application.ApplyFundsOutcomeService.Command;
import ec.gob.sumak.works.application.ApplyFundsOutcomeService.Kind;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads {@code FundsReserved} / {@code FundsRejected} (the {@code state} field tells which). Only
 * answers about payment vouchers concern this service; others are skipped, not refused.
 */
final class FundsOutcomeParser {
  static final String VOUCHER_SOURCE = "PAYMENT_VOUCHER";
  private static final JsonMapper MAPPER =
      JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

  private FundsOutcomeParser() {}

  /** Empty when the answer is about another kind of source. */
  static Optional<Command> parse(byte[] raw) throws MalformedFundsOutcomeException {
    var root = read(raw);
    var kind =
        switch (text(root, "state")) {
          case "RESERVED" -> Kind.RESERVED;
          case "REJECTED" -> Kind.REJECTED;
          default -> throw new MalformedFundsOutcomeException("field state is not an outcome");
        };
    if (!VOUCHER_SOURCE.equals(text(root, "sourceKind"))) {
      return Optional.empty();
    }
    try {
      return Optional.of(
          new Command(
              id(root, "eventId"),
              ConsumedRecords.sha256(raw),
              kind,
              id(root, "requestRef"),
              id(root, "sourceRef"),
              kind == Kind.RESERVED ? id(root, "commitmentRef") : null,
              kind == Kind.RESERVED ? amount(root) : null,
              kind == Kind.REJECTED ? text(root, "reasonCode") : null));
    } catch (IllegalArgumentException | NullPointerException invalid) {
      throw new MalformedFundsOutcomeException("outcome fields are invalid");
    }
  }

  private static JsonNode read(byte[] raw) throws MalformedFundsOutcomeException {
    if (raw == null || raw.length == 0) {
      throw new MalformedFundsOutcomeException("empty record");
    }
    try {
      var root = MAPPER.readTree(raw);
      if (root == null || !root.isObject()) {
        throw new MalformedFundsOutcomeException("event is not a JSON object");
      }
      return root;
    } catch (JacksonException notJson) {
      throw new MalformedFundsOutcomeException("not valid JSON");
    }
  }

  private static String text(JsonNode node, String field) throws MalformedFundsOutcomeException {
    var value = node.get(field);
    if (value == null || !value.isString()) {
      throw new MalformedFundsOutcomeException("field " + field + " is missing or not a string");
    }
    return value.asString();
  }

  private static UUID id(JsonNode node, String field) throws MalformedFundsOutcomeException {
    var value = text(node, field);
    try {
      var parsed = UUID.fromString(value);
      if (parsed.toString().equalsIgnoreCase(value)) {
        return parsed;
      }
    } catch (IllegalArgumentException invalid) {
      // reported below with the field name only
    }
    throw new MalformedFundsOutcomeException("field " + field + " is not a UUID");
  }

  /** A JSON number or a decimal string; never a binary float, so the cents stay exact. */
  private static BigDecimal amount(JsonNode node) throws MalformedFundsOutcomeException {
    var value = node.get("amount");
    try {
      if (value != null && value.isNumber()) {
        return value.decimalValue();
      }
      if (value != null && value.isString()) {
        return new BigDecimal(value.asString());
      }
    } catch (NumberFormatException invalid) {
      throw new MalformedFundsOutcomeException("field amount is not a number");
    }
    throw new MalformedFundsOutcomeException("field amount is missing");
  }
}
