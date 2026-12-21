package ec.gob.sumak.geo.adapter.out;

import ec.gob.sumak.messaging.LeasedEvent;
import java.time.Instant;
import java.util.UUID;

public record OutboxMessage(
    UUID eventId, UUID key, String eventType, String payload, int attempts, Instant leaseUntil)
    implements LeasedEvent {}
