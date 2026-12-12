package ec.gob.sumak.notification.application.port;

import java.time.Instant;
import java.util.List;

/** Relay side of the outbox: lease, acknowledge, reschedule. */
public interface OutboxStore {
  /**
   * Leases due events, oldest first. Only the lowest pending version of each aggregate is eligible,
   * and an event under an unexpired lease is not returned.
   */
  List<OutboxMessage> lease(int limit, Instant now, Instant leaseUntil);

  /** Records a broker acknowledgement. */
  void markPublished(OutboxMessage message, Instant publishedAt);

  /**
   * Keeps the event pending, counts the attempt and releases the lease. Ignored if the lease is no
   * longer held.
   */
  void reschedule(OutboxMessage message, Instant nextAttemptAt);
}
