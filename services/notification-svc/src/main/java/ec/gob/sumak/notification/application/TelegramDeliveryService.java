package ec.gob.sumak.notification.application;

import ec.gob.sumak.notification.application.port.DeliveryStore;
import ec.gob.sumak.notification.application.port.DeliveryStore.Status;
import ec.gob.sumak.notification.application.port.DestinationStore;
import ec.gob.sumak.notification.application.port.TelegramDispatcher;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends one Telegram delivery through the dispatcher port and records the outcome. State machine:
 * PENDING, claimed (UNKNOWN/IN_FLIGHT), then SENT, FAILED, UNKNOWN or back to PENDING when the
 * receiver certainly did not process the request. An UNKNOWN delivery is never resent. Never
 * throws: a failure here must not affect the in-app notification nor the consumer.
 */
public final class TelegramDeliveryService {
  private static final Logger LOG = LoggerFactory.getLogger(TelegramDeliveryService.class);
  private static final String OPERATION = "telegram_deliver";
  static final int MAX_ATTEMPTS = 3;

  private final DeliveryStore deliveries;
  private final DestinationStore destinations;
  private final TelegramDispatcher dispatcher;
  private final Clock clock;

  public TelegramDeliveryService(
      DeliveryStore deliveries,
      DestinationStore destinations,
      TelegramDispatcher dispatcher,
      Clock clock) {
    this.deliveries = deliveries;
    this.destinations = destinations;
    this.dispatcher = dispatcher;
    this.clock = clock;
  }

  public void deliver(UUID deliveryId) {
    try {
      attempt(deliveryId);
    } catch (RuntimeException failure) {
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "DELIVERY_ERROR")
          .log("Telegram delivery failed unexpectedly: {}", failure.getClass().getSimpleName());
    }
  }

  private void attempt(UUID deliveryId) {
    long started = System.nanoTime();
    var claimed = deliveries.claim(deliveryId);
    if (claimed.isEmpty()) {
      LOG.atDebug().addKeyValue("operation", OPERATION).log("Delivery is not pending; skipped");
      return;
    }
    var delivery = claimed.get();
    var chatId = destinations.activeChatId(delivery.recipientRef());
    if (chatId.isEmpty()) {
      deliveries.finish(deliveryId, Status.FAILED, "NO_DESTINATION");
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "NO_DESTINATION")
          .log("Recipient has no active Telegram destination delivery_id={}", deliveryId);
      return;
    }
    TelegramDispatcher.Attempt result;
    try {
      result =
          dispatcher.send(
              new TelegramDispatcher.Message(
                  deliveryId, chatId.get(), delivery.templateCode(), delivery.variables()));
    } catch (RuntimeException failure) {
      // The request may have left: never resend.
      deliveries.finish(deliveryId, Status.UNKNOWN, "DISPATCH_ERROR");
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "DISPATCH_ERROR")
          .log("Telegram dispatch raised {}", failure.getClass().getSimpleName());
      return;
    }
    switch (result.outcome()) {
      case SENT -> {
        deliveries.finish(deliveryId, Status.SENT, null);
        LOG.atInfo()
            .addKeyValue("operation", OPERATION)
            .addKeyValue("duration_ms", millisSince(started))
            .log("Telegram delivery sent delivery_id={}", deliveryId);
      }
      case FAILED -> {
        deliveries.finish(deliveryId, Status.FAILED, reason(result));
        LOG.atWarn()
            .addKeyValue("operation", OPERATION)
            .addKeyValue("error_code", reason(result))
            .log("Telegram delivery failed delivery_id={}", deliveryId);
      }
      case RETRY_NOT_SENT -> {
        if (delivery.attempts() >= MAX_ATTEMPTS) {
          deliveries.finish(deliveryId, Status.FAILED, "RETRIES_EXHAUSTED");
          LOG.atError()
              .addKeyValue("operation", OPERATION)
              .addKeyValue("error_code", "RETRIES_EXHAUSTED")
              .log("Telegram delivery gave up delivery_id={}", deliveryId);
        } else {
          deliveries.finish(deliveryId, Status.PENDING, reason(result));
          LOG.atWarn()
              .addKeyValue("operation", OPERATION)
              .addKeyValue("error_code", reason(result))
              .log("Telegram delivery will be retried delivery_id={}", deliveryId);
        }
      }
      case UNKNOWN, RETRY_UNCERTAIN -> {
        deliveries.finish(deliveryId, Status.UNKNOWN, reason(result));
        LOG.atWarn()
            .addKeyValue("operation", OPERATION)
            .addKeyValue("error_code", reason(result))
            .log("Telegram delivery outcome unknown, not resent delivery_id={}", deliveryId);
      }
    }
  }

  /** Retries deliveries left PENDING (not sent yet, or released by a retryable answer). */
  public int sweepPending(Duration olderThan, int limit) {
    var stale = deliveries.stalePending(clock.instant().minus(olderThan), limit);
    for (UUID id : stale) {
      deliver(id);
    }
    if (!stale.isEmpty()) {
      LOG.atInfo()
          .addKeyValue("operation", "telegram_sweep")
          .log("Swept {} pending Telegram deliveries", stale.size());
    }
    return stale.size();
  }

  private static String reason(TelegramDispatcher.Attempt attempt) {
    return attempt.reasonCode() == null ? attempt.outcome().name() : attempt.reasonCode();
  }

  private static long millisSince(long startedNanos) {
    return (System.nanoTime() - startedNanos) / 1_000_000;
  }
}
