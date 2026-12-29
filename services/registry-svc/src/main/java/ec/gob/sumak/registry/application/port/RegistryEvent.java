package ec.gob.sumak.registry.application.port;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** A fact written to the outbox in the transaction of the state change. No personal data. */
public record RegistryEvent(
    UUID eventId,
    String aggregateType,
    UUID aggregateRef,
    long aggregateVersion,
    String eventType,
    int schemaVersion,
    String payload,
    Instant occurredAt) {
  public RegistryEvent {
    Objects.requireNonNull(eventId, "eventId");
    Objects.requireNonNull(aggregateType, "aggregateType");
    Objects.requireNonNull(aggregateRef, "aggregateRef");
    Objects.requireNonNull(eventType, "eventType");
    Objects.requireNonNull(payload, "payload");
    Objects.requireNonNull(occurredAt, "occurredAt");
  }
}
