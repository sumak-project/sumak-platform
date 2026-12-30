package ec.gob.sumak.voteeligibility.adapter.out;

import ec.gob.sumak.messaging.LeasedEvent;
import java.time.Instant;
import java.util.UUID;

/** A pending outbox row leased to a relay (the relay itself is wired in a later slice). */
record OutboxMessage(
    UUID eventId, UUID key, String eventType, String payload, int attempts, Instant leaseUntil)
    implements LeasedEvent {}
