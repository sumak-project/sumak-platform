package ec.gob.sumak.budget.query;

import java.time.Instant;
import java.util.UUID;

/**
 * The parsed {@code BudgetPublished} fact (contracts/events/budget-v1.asyncapi.yaml). {@code
 * digest} is the SHA-256 of the received bytes and detects an event id reused with other content.
 */
public record BudgetPublishedFact(
    UUID eventId,
    Instant occurredAt,
    long aggregateVersion,
    UUID budgetVersionRef,
    int year,
    long publicationVersion,
    Instant publishedAt,
    String digest) {
  public static final int MIN_YEAR = 2000;
  public static final int MAX_YEAR = 2100;

  public BudgetPublishedFact {
    if (year < MIN_YEAR || year > MAX_YEAR) {
      throw new IllegalArgumentException("year out of range");
    }
    if (aggregateVersion < 1 || publicationVersion < 1) {
      throw new IllegalArgumentException("versions start at 1");
    }
  }
}
