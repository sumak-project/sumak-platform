package ec.gob.sumak.incident.application.port;

import ec.gob.sumak.messaging.LeasedEvent;
import java.time.Instant;
import java.util.UUID;

/** A pending event leased to one relay; {@code payload} may hold the GPS point. */
public record OutboxMessage(
    UUID eventId, UUID key, String eventType, String payload, int attempts, Instant leaseUntil)
    implements LeasedEvent {
  @Override
  public String toString() {
    return "OutboxMessage[eventId=" + eventId + ", eventType=" + eventType + "]";
  }
}
