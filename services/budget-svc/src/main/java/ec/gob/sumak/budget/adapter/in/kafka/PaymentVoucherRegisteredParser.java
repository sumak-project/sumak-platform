package ec.gob.sumak.budget.adapter.in.kafka;

import ec.gob.sumak.budget.application.ReserveFundsService.Command;
import ec.gob.sumak.budget.domain.FundsRequest;
import ec.gob.sumak.messaging.ConsumedRecords;
import java.math.BigDecimal;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads {@code PaymentVoucherRegistered} into a funds request: the voucher (certificate) is the
 * source and {@code claimedAmount} the amount to reserve. Failures name the field only.
 */
final class PaymentVoucherRegisteredParser {
  static final String SOURCE_KIND = "PAYMENT_VOUCHER";
  private static final JsonMapper MAPPER =
      JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

  private PaymentVoucherRegisteredParser() {}

  static Command parse(byte[] raw) throws MalformedFundsRequestException {
    if (raw == null || raw.length == 0) {
      throw new MalformedFundsRequestException("empty record");
    }
    JsonNode root;
    try {
      root = MAPPER.readTree(raw);
    } catch (JacksonException notJson) {
      throw new MalformedFundsRequestException("not valid JSON");
    }
    if (root == null || !root.isObject()) {
      throw new MalformedFundsRequestException("event is not a JSON object");
    }
    UUID certificateRef = uuid(root, "certificateRef");
    UUID eventId = uuid(root, "eventId");
    uuid(root, "workRef");
    try {
      var request =
          new FundsRequest(
              uuid(root, "requestRef"),
              SOURCE_KIND,
              certificateRef,
              uuid(root, "lineRef"),
              amount(root));
      return new Command(eventId, ConsumedRecords.sha256(raw), request);
    } catch (IllegalArgumentException invalid) {
      throw new MalformedFundsRequestException("claimedAmount is not a positive USD amount");
    }
  }

  private static UUID uuid(JsonNode node, String field) throws MalformedFundsRequestException {
    JsonNode value = node.get(field);
    if (value == null || !value.isString()) {
      throw new MalformedFundsRequestException("field " + field + " is missing or not a string");
    }
    try {
      return UUID.fromString(value.asString());
    } catch (IllegalArgumentException invalid) {
      throw new MalformedFundsRequestException("field " + field + " is not a UUID");
    }
  }

  /** A JSON number or a decimal string; never a binary float, so the cents stay exact. */
  private static BigDecimal amount(JsonNode node) throws MalformedFundsRequestException {
    JsonNode value = node.get("claimedAmount");
    try {
      if (value != null && value.isNumber()) {
        return value.decimalValue();
      }
      if (value != null && value.isString()) {
        return new BigDecimal(value.asString());
      }
    } catch (NumberFormatException invalid) {
      throw new MalformedFundsRequestException("field claimedAmount is not a number");
    }
    throw new MalformedFundsRequestException("field claimedAmount is missing");
  }
}
