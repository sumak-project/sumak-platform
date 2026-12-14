package ec.gob.sumak.notification.application.port;

import ec.gob.sumak.messaging.PendingEvent;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** One event to store: the envelope JSON is already built and contains no personal data. */
public record OutboxEvent(
    UUID eventId,
    String aggregateType,
    UUID aggregateRef,
    long aggregateVersion,
    String eventType,
    int schemaVersion,
    String envelope,
    Instant occurredAt)
    implements PendingEvent {
  public OutboxEvent {
    Objects.requireNonNull(eventId, "eventId");
    Objects.requireNonNull(aggregateType, "aggregateType");
    Objects.requireNonNull(aggregateRef, "aggregateRef");
    Objects.requireNonNull(eventType, "eventType");
    Objects.requireNonNull(envelope, "envelope");
    Objects.requireNonNull(occurredAt, "occurredAt");
    if (aggregateVersion < 1 || schemaVersion < 1) {
      throw new IllegalArgumentException("versions must be positive");
    }
  }
}
