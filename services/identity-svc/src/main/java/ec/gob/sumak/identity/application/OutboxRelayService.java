package ec.gob.sumak.identity.application;

import ec.gob.sumak.identity.application.port.EventPublicationException;
import ec.gob.sumak.identity.application.port.EventPublisher;
import ec.gob.sumak.identity.application.port.OutboxStore;
import java.time.Clock;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * Delivers pending outbox events at least once. An event is marked published only after the broker
 * acknowledged it; otherwise it stays pending and is retried with the same event id after a capped
 * exponential delay. No attempt limit applies.
 */
public final class OutboxRelayService {
  static final Duration FIRST_DELAY = Duration.ofSeconds(1);
  static final Duration MAX_DELAY = Duration.ofMinutes(1);

  private final OutboxStore store;
  private final EventPublisher publisher;
  private final Clock clock;
  private final int batchSize;
  private final Duration lease;

  /** The lease should outlast the delivery of a whole batch, or events may be sent twice. */
  public OutboxRelayService(
      OutboxStore store, EventPublisher publisher, Clock clock, int batchSize, Duration lease) {
    this.store = Objects.requireNonNull(store, "store");
    this.publisher = Objects.requireNonNull(publisher, "publisher");
    this.clock = Objects.requireNonNull(clock, "clock");
    if (batchSize < 1) {
      throw new IllegalArgumentException("batchSize must be positive");
    }
    this.batchSize = batchSize;
    if (Objects.requireNonNull(lease, "lease").compareTo(Duration.ZERO) <= 0) {
      throw new IllegalArgumentException("lease must be positive");
    }
    this.lease = lease;
  }

  /** Runs one batch and returns how many events were acknowledged. */
  public int relayBatch() {
    var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    int published = 0;
    for (var message : store.lease(batchSize, now, now.plus(lease))) {
      try {
        publisher.publish(message);
      } catch (EventPublicationException failure) {
        store.reschedule(message, clock.instant().plus(delay(message.attempts())));
        continue;
      }
      store.markPublished(message, clock.instant());
      published++;
    }
    return published;
  }

  static Duration delay(int priorAttempts) {
    var delay = FIRST_DELAY.multipliedBy(1L << Math.min(Math.max(priorAttempts, 0), 6));
    return delay.compareTo(MAX_DELAY) > 0 ? MAX_DELAY : delay;
  }
}
