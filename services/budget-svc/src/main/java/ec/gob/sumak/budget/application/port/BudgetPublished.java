package ec.gob.sumak.budget.application.port;

import java.time.Instant;
import java.util.UUID;

/** The fact of {@code contracts/events/budget-v1.asyncapi.yaml}. */
public record BudgetPublished(
    UUID eventId,
    Instant occurredAt,
    UUID budgetVersionRef,
    long aggregateVersion,
    int year,
    long publicationVersion,
    Instant asOf) {}
