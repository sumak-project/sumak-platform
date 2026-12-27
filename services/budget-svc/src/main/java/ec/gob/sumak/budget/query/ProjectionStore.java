package ec.gob.sumak.budget.query;

import java.time.Instant;

/** Write port of the read model. Inbox record and item change commit atomically or not at all. */
public interface ProjectionStore {
  /**
   * @throws EventIntegrityException the event id was seen with another digest
   * @throws ProjectionStoreException the store failed; the caller retries
   */
  ApplyOutcome apply(BudgetPublishedFact fact, Instant projectedAt);
}
