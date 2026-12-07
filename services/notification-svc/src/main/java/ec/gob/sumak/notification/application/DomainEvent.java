package ec.gob.sumak.notification.application;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * A fact received from another service or derived from an identity-provider event, reduced to what
 * notifications need. {@code payload} holds flat string fields of the original payload; the adapter
 * that parses the transport format decides which fields are copied.
 */
public record DomainEvent(
    UUID eventId,
    String eventType,
    Instant occurredAt,
    UUID aggregateRef,
    Map<String, String> payload) {
  public DomainEvent {
    if (eventId == null || eventType == null || occurredAt == null || aggregateRef == null) {
      throw new IllegalArgumentException("event identity fields must be present");
    }
    payload = payload == null ? Map.of() : Map.copyOf(payload);
  }
}
