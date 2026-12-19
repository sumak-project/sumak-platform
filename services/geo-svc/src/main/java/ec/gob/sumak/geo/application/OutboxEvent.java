package ec.gob.sumak.geo.application;

import ec.gob.sumak.messaging.PendingEvent;
import java.time.Instant;
import java.util.UUID;

public record OutboxEvent(
    UUID eventId,
    String aggregateType,
    UUID aggregateRef,
    long aggregateVersion,
    String eventType,
    int schemaVersion,
    String envelope,
    Instant occurredAt)
    implements PendingEvent {}
