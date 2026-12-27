package ec.gob.sumak.budget.query;

import java.time.Instant;
import java.util.UUID;

/**
 * One OVERVIEW item of the read model: a published budget version. Amounts are not part of the fact
 * (the contract carries none), so they are not projected; see the README exceptions.
 */
public record PublishedBudget(
    int year,
    UUID budgetVersionRef,
    long publicationVersion,
    Instant publishedAt,
    UUID sourceEventId,
    long sourceVersion,
    Instant projectionUpdatedAt) {

  public static PublishedBudget from(BudgetPublishedFact fact, Instant projectedAt) {
    return new PublishedBudget(
        fact.year(),
        fact.budgetVersionRef(),
        fact.publicationVersion(),
        fact.publishedAt(),
        fact.eventId(),
        fact.aggregateVersion(),
        projectedAt);
  }
}
