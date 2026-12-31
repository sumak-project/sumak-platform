package ec.gob.sumak.works.application.port;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Fact {@code WorkChanged} of {@code contracts/events/works-v1.asyncapi.yaml}. {@code change} is
 * CREATED, UPDATED or PROGRESS_UPDATED.
 */
public record WorkChanged(
    UUID eventId,
    Instant occurredAt,
    UUID workRef,
    long aggregateVersion,
    UUID parishRef,
    String change,
    String status,
    BigDecimal physicalProgress,
    BigDecimal financialProgress) {}
