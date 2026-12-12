package ec.gob.sumak.notification.application;

import ec.gob.sumak.notification.application.port.EventPublicationException;
import ec.gob.sumak.notification.application.port.EventPublisher;
import ec.gob.sumak.notification.application.port.OutboxStore;
import java.time.Clock;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Delivers pending outbox events at least once. An event is marked published only after the broker
 * acknowledged it; otherwise it stays pending and is retried with the same event id after a capped
 * exponential delay (1 s doubling to 60 s, persisted in {@code next_attempt_at}). No attempt limit
 * applies. Logs carry event ids only, never payloads.
 */
public final class OutboxRelayService {
  private static final Logger LOG = LoggerFactory.getLogger(OutboxRelayService.class);
  private static final String OPERATION = "relay_outbox";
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
    long started = System.nanoTime();
    int published = 0;
    var leased = store.lease(batchSize, now, now.plus(lease));
    LOG.atDebug()
        .addKeyValue("operation", OPERATION)
        .log("outbox batch leased: {} events", leased.size());
    for (var message : leased) {
      try {
        publisher.publish(message);
      } catch (EventPublicationException failure) {
        var delay = delay(message.attempts());
        store.reschedule(message, clock.instant().plus(delay));
        LOG.atWarn()
            .addKeyValue("operation", OPERATION)
            .addKeyValue("error_code", "EVENT_NOT_ACKNOWLEDGED")
            .log(
                "outbox event {} not acknowledged on attempt {}; retry in {} s",
                message.eventId(),
                message.attempts() + 1,
                delay.toSeconds());
        continue;
      }
      store.markPublished(message, clock.instant());
      published++;
    }
    if (published > 0) {
      LOG.atInfo()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("duration_ms", (System.nanoTime() - started) / 1_000_000)
          .log("outbox batch relayed: {} events acknowledged", published);
    }
    return published;
  }

  static Duration delay(int priorAttempts) {
    var delay = FIRST_DELAY.multipliedBy(1L << Math.min(Math.max(priorAttempts, 0), 6));
    return delay.compareTo(MAX_DELAY) > 0 ? MAX_DELAY : delay;
  }
}
