package ec.gob.sumak.budget.query;

/**
 * What the projection did with one fact. Every outcome except an exception lets the offset commit.
 */
public enum ApplyOutcome {
  /** The read item was written together with its inbox record. */
  APPLIED,
  /** The event id was already processed: no second effect. */
  DUPLICATE,
  /** A newer version of the item exists; the older fact is recorded and ignored. */
  STALE
}
