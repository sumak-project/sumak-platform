package ec.gob.sumak.messaging;

import java.time.Instant;
import java.util.UUID;

/** One event to append to the outbox; the envelope JSON is already built. */
public interface PendingEvent {
  UUID eventId();

  String aggregateType();

  UUID aggregateRef();

  long aggregateVersion();

  String eventType();

  int schemaVersion();

  String envelope();

  Instant occurredAt();
}
