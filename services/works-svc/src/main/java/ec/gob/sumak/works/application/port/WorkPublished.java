package ec.gob.sumak.works.application.port;

import java.time.Instant;
import java.util.UUID;

/** The fact of {@code contracts/events/works-v1.asyncapi.yaml}; {@code incidentRef} may be null. */
public record WorkPublished(
    UUID eventId,
    Instant occurredAt,
    UUID workRef,
    long aggregateVersion,
    UUID parishRef,
    long publicationVersion,
    UUID incidentRef) {}
