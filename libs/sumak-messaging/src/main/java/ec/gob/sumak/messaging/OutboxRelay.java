package ec.gob.sumak.messaging;

import java.time.Clock;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.function.Consumer;
import org.slf4j.Logger;

/**
 * Delivers pending outbox events at least once. An event is marked published only after the broker
 * acknowledged it; otherwise it stays pending and is retried with the same event id after a capped
 * exponential delay (1 s doubling to 60 s, persisted in {@code next_attempt_at}). No attempt limit
 * applies. Logs carry event ids only, never payloads, under the logger of the owning service.
 */
public final class OutboxRelay<M extends LeasedEvent> {
  private static final String OPERATION = "relay_outbox";
  private static final Duration FIRST_DELAY = Duration.ofSeconds(1);
  private static final Duration MAX_DELAY = Duration.ofMinutes(1);

  private final Logger log;
  private final RelayStore<M> store;
  private final Consumer<M> publisher;
  private final Class<? extends RuntimeException> notAcknowledged;
  private final Clock clock;
  private final Duration lease;
  private final int batchSize;

  /**
   * @param publisher returns normally only when the broker acknowledged the event
   * @param notAcknowledged the failure of {@code publisher} that reschedules the event
   * @param lease should outlast the delivery of a whole batch, or events may be sent twice
   */
  public OutboxRelay(
      Logger log,
      RelayStore<M> store,
      Consumer<M> publisher,
      Class<? extends RuntimeException> notAcknowledged,
      Clock clock,
      Batch batch) {
    this.log = Objects.requireNonNull(log, "log");
    this.store = Objects.requireNonNull(store, "store");
    this.publisher = Objects.requireNonNull(publisher, "publisher");
    this.notAcknowledged = Objects.requireNonNull(notAcknowledged, "notAcknowledged");
    this.clock = Objects.requireNonNull(clock, "clock");
    if (batch.size() < 1) {
      throw new IllegalArgumentException("batchSize must be positive");
    }
    this.batchSize = batch.size();
    if (Objects.requireNonNull(batch.lease(), "lease").compareTo(Duration.ZERO) <= 0) {
      throw new IllegalArgumentException("lease must be positive");
    }
    this.lease = batch.lease();
  }

  /** Size of one batch and how long its rows stay leased. */
  public record Batch(int size, Duration lease) {}

  /** Runs one batch and returns how many events were acknowledged. */
  public int relayBatch() {
    var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    long started = System.nanoTime();
    int published = 0;
    var leased = store.lease(batchSize, now, now.plus(lease));
    log.atDebug()
        .addKeyValue("operation", OPERATION)
        .log("outbox batch leased: {} events", leased.size());
    for (var message : leased) {
      if (deliver(message)) {
        published++;
      }
    }
    if (published > 0) {
      log.atInfo()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("duration_ms", (System.nanoTime() - started) / 1_000_000)
          .log("outbox batch relayed: {} events acknowledged", published);
    }
    return published;
  }

  private boolean deliver(M message) {
    try {
      publisher.accept(message);
    } catch (RuntimeException failure) {
      if (!notAcknowledged.isInstance(failure)) {
        throw failure;
      }
      var delay = delay(message.attempts());
      store.reschedule(message, clock.instant().plus(delay));
      log.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "EVENT_NOT_ACKNOWLEDGED")
          .log(
              "outbox event {} not acknowledged on attempt {}; retry in {} s",
              message.eventId(),
              message.attempts() + 1,
              delay.toSeconds());
      return false;
    }
    store.markPublished(message, clock.instant());
    return true;
  }

  /** Delay before the next attempt after {@code priorAttempts} failed ones. */
  public static Duration delay(int priorAttempts) {
    var delay = FIRST_DELAY.multipliedBy(1L << Math.min(Math.max(priorAttempts, 0), 6));
    return delay.compareTo(MAX_DELAY) > 0 ? MAX_DELAY : delay;
  }
}
