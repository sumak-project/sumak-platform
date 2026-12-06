package ec.gob.sumak.config.application;

import ec.gob.sumak.config.application.port.ConfigRuleNotification;
import ec.gob.sumak.config.application.port.NotificationDeliveryStore;
import ec.gob.sumak.config.application.port.NotificationDeliveryStore.State;
import ec.gob.sumak.config.application.port.NotificationGateway;
import ec.gob.sumak.config.application.port.NotificationGateway.Attempt;
import ec.gob.sumak.config.application.port.NotificationGateway.Outcome;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.DoubleSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Delivers committed configuration events to the notification webhook with the bounds of {@code
 * integration/n8n/README.md}. It runs after the publication transaction, so a delivery problem
 * never fails or rolls back a configuration change.
 */
public final class NotificationWebhookService {
  private static final Logger LOG = LoggerFactory.getLogger(NotificationWebhookService.class);
  private static final int MAX_ATTEMPTS = 3;
  private static final Duration MAX_AGE = Duration.ofMinutes(5);
  private static final List<Duration> BACKOFF =
      List.of(Duration.ofSeconds(2), Duration.ofSeconds(8));
  private static final double JITTER = 0.2;

  /** Waits between attempts. */
  @FunctionalInterface
  public interface Pause {
    void await(Duration delay) throws InterruptedException;
  }

  /** The recorded result of one delivery. */
  public record Delivery(ConfigRuleNotification notification, State state, String reason) {}

  private final NotificationDeliveryStore store;
  private final NotificationGateway gateway;
  private final Clock clock;
  private final Pause pause;
  private final DoubleSupplier random;

  /**
   * @param random values in [0, 1) used to jitter the backoff
   */
  public NotificationWebhookService(
      NotificationDeliveryStore store,
      NotificationGateway gateway,
      Clock clock,
      Pause pause,
      DoubleSupplier random) {
    this.store = Objects.requireNonNull(store, "store");
    this.gateway = Objects.requireNonNull(gateway, "gateway");
    this.clock = Objects.requireNonNull(clock, "clock");
    this.pause = Objects.requireNonNull(pause, "pause");
    this.random = Objects.requireNonNull(random, "random");
  }

  /** Delivers at most one pending event; empty if none is due. */
  public Optional<Delivery> deliverNext() {
    var now = clock.instant();
    var claimed = store.claimNext(now, now.minus(MAX_AGE));
    if (claimed.isEmpty()) {
      LOG.atDebug().addKeyValue("operation", "notify_webhook").log("no notification is due");
    }
    return claimed.map(this::deliver);
  }

  private Delivery deliver(ConfigRuleNotification notification) {
    Attempt last = null;
    long started = System.nanoTime();
    for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
      if (attempt > 0 && !waitBeforeRetry(attempt)) {
        return exhausted(notification, last, "INTERRUPTED", started);
      }
      var sentAt = clock.instant();
      if (sentAt.isAfter(notification.occurredAt().plus(MAX_AGE))) {
        return exhausted(notification, last, "MAX_AGE_EXCEEDED", started);
      }
      last = gateway.send(notification, sentAt);
      var terminal = terminalState(last.outcome());
      if (terminal.isPresent()) {
        return finish(notification, terminal.get(), last.reason(), started);
      }
      LOG.atWarn()
          .addKeyValue("operation", "notify_webhook")
          .addKeyValue("error_code", code(last.reason()))
          .log(
              "notification {} attempt {} of {} not delivered",
              notification.deliveryId(),
              attempt + 1,
              MAX_ATTEMPTS);
    }
    return exhausted(notification, last, "ATTEMPTS_EXHAUSTED", started);
  }

  private static Optional<State> terminalState(Outcome outcome) {
    return switch (outcome) {
      case SENT -> Optional.of(State.SENT);
      case FAILED -> Optional.of(State.FAILED);
      case UNKNOWN -> Optional.of(State.UNKNOWN);
      case RETRY_NOT_SENT, RETRY_UNCERTAIN -> Optional.empty();
    };
  }

  private boolean waitBeforeRetry(int attempt) {
    var base = BACKOFF.get(attempt - 1).toMillis();
    var factor = 1 - JITTER + 2 * JITTER * random.getAsDouble();
    try {
      pause.await(Duration.ofMillis(Math.round(base * factor)));
      return true;
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  /** Without an attempt, or when the last one proves nothing was sent, the delivery failed. */
  private Delivery exhausted(
      ConfigRuleNotification notification, Attempt last, String cause, long started) {
    if (last == null) {
      return finish(notification, State.FAILED, cause, started);
    }
    var state = last.outcome() == Outcome.RETRY_NOT_SENT ? State.FAILED : State.UNKNOWN;
    return finish(notification, state, cause + ":" + last.reason(), started);
  }

  private Delivery finish(
      ConfigRuleNotification notification, State state, String reason, long started) {
    store.record(notification, state, reason);
    var log = state == State.SENT ? LOG.atInfo() : LOG.atWarn();
    if (state != State.SENT) {
      log = log.addKeyValue("error_code", code(reason));
    }
    log.addKeyValue("operation", "notify_webhook")
        .addKeyValue("duration_ms", (System.nanoTime() - started) / 1_000_000)
        .log(
            "notification {} of event {} recorded {} ({})",
            notification.deliveryId(),
            notification.eventId(),
            state,
            reason);
    return new Delivery(notification, state, reason);
  }

  /** Reasons are fixed codes, optionally chained with a colon; the log field takes one token. */
  private static String code(String reason) {
    return reason == null ? "UNKNOWN" : reason.replace(':', '.');
  }
}
