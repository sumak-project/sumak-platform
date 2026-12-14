package ec.gob.sumak.messaging;

import java.time.Instant;
import java.util.UUID;

record TestEvent(
    UUID eventId, UUID key, String eventType, String payload, int attempts, Instant leaseUntil)
    implements LeasedEvent {
  static TestEvent of(String eventType, int attempts) {
    return new TestEvent(
        UUID.randomUUID(),
        UUID.randomUUID(),
        eventType,
        "{\"synthetic\":true}",
        attempts,
        Instant.parse("2026-01-01T00:00:00Z"));
  }
}
