package ec.gob.sumak.config.application.port;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One claimed notification of a committed {@code ConfigurationRulePublished} event. Holds only the
 * fields of the webhook contract and what identifies the delivery.
 */
public record ConfigRuleNotification(
    UUID eventId,
    UUID deliveryId,
    String destinationRef,
    String ruleCode,
    long ruleVersion,
    Instant effectiveFrom,
    Instant occurredAt) {
  public ConfigRuleNotification {
    Objects.requireNonNull(eventId, "eventId");
    Objects.requireNonNull(deliveryId, "deliveryId");
    Objects.requireNonNull(destinationRef, "destinationRef");
    Objects.requireNonNull(ruleCode, "ruleCode");
    Objects.requireNonNull(effectiveFrom, "effectiveFrom");
    Objects.requireNonNull(occurredAt, "occurredAt");
  }
}
