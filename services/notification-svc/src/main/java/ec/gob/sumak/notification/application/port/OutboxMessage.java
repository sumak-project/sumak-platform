package ec.gob.sumak.notification.application.port;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A pending event leased to one relay. {@code key} is the Kafka partition key (the recipient
 * reference), {@code payload} the stored envelope JSON, {@code attempts} the failed deliveries so
 * far and {@code leaseUntil} identifies the lease.
 */
public record OutboxMessage(
    UUID eventId, UUID key, String eventType, String payload, int attempts, Instant leaseUntil) {
  public OutboxMessage {
    Objects.requireNonNull(eventId, "eventId");
    Objects.requireNonNull(key, "key");
    Objects.requireNonNull(eventType, "eventType");
    Objects.requireNonNull(payload, "payload");
    Objects.requireNonNull(leaseUntil, "leaseUntil");
  }
}
