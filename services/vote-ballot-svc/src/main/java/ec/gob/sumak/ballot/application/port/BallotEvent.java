package ec.gob.sumak.ballot.application.port;

import java.time.Instant;
import java.util.UUID;

/** A fact to publish, in the shape of the local outbox row. Process level only. */
public record BallotEvent(
    UUID eventId,
    String aggregateType,
    UUID aggregateRef,
    long aggregateVersion,
    String eventType,
    int schemaVersion,
    String payload,
    Instant occurredAt) {}
