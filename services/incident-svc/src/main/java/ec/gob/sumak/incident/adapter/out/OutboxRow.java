package ec.gob.sumak.incident.adapter.out;

import ec.gob.sumak.messaging.PendingEvent;
import java.time.Instant;
import java.util.UUID;

/** One outbox row; {@code envelope} may hold the GPS point. */
record OutboxRow(
    UUID eventId,
    String eventType,
    UUID aggregateRef,
    long aggregateVersion,
    String envelope,
    Instant occurredAt)
    implements PendingEvent {
  static final String REPORTED = "IncidentReported";
  static final String STATUS_CHANGED = "IncidentStatusChanged";

  @Override
  public String aggregateType() {
    return "incident";
  }

  @Override
  public int schemaVersion() {
    return 1;
  }

  @Override
  public String toString() {
    return "OutboxRow[eventId=" + eventId + ", eventType=" + eventType + "]";
  }
}
