package ec.gob.sumak.messaging;

import java.time.Instant;
import java.util.List;

/** Relay side of the outbox: lease, acknowledge, reschedule. */
public interface RelayStore<M extends LeasedEvent> {
  /**
   * Leases due events, oldest first. Only the lowest pending version of each aggregate is eligible,
   * and an event under an unexpired lease is not returned.
   */
  List<M> lease(int limit, Instant now, Instant leaseUntil);

  /** Records a broker acknowledgement. */
  void markPublished(M message, Instant publishedAt);

  /**
   * Keeps the event pending, counts the attempt and releases the lease. Ignored if the lease is no
   * longer held.
   */
  void reschedule(M message, Instant nextAttemptAt);
}
