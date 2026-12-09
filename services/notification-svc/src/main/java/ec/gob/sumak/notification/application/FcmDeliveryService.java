package ec.gob.sumak.notification.application;

import ec.gob.sumak.notification.application.port.DeliveryStore.Status;
import ec.gob.sumak.notification.application.port.DeviceStore;
import ec.gob.sumak.notification.application.port.FcmDeliveryStore;
import ec.gob.sumak.notification.application.port.FcmDispatcher;
import ec.gob.sumak.notification.application.port.InboxStore;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends one FCM delivery (one device) through the dispatcher port and records the outcome. Same
 * state machine as the Telegram channel: PENDING, claimed (UNKNOWN/IN_FLIGHT), then SENT, FAILED,
 * UNKNOWN or back to PENDING when the provider certainly did not process the request (at most
 * {@value #MAX_ATTEMPTS} attempts). A token the provider rejects disables the device. A device
 * revoked after the delivery was queued is never sent to. Never throws and never logs a token.
 */
public final class FcmDeliveryService {
  private static final Logger LOG = LoggerFactory.getLogger(FcmDeliveryService.class);
  private static final String OPERATION = "fcm_deliver";
  private static final String CHANNEL = "FCM";
  private static final String LANGUAGE = "es";
  static final int MAX_ATTEMPTS = 3;

  private final FcmDeliveryStore deliveries;
  private final DeviceStore devices;
  private final InboxStore templates;
  private final FcmDispatcher dispatcher;
  private final Clock clock;

  public FcmDeliveryService(
      FcmDeliveryStore deliveries,
      DeviceStore devices,
      InboxStore templates,
      FcmDispatcher dispatcher,
      Clock clock) {
    this.deliveries = deliveries;
    this.devices = devices;
    this.templates = templates;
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
          .log("FCM delivery failed unexpectedly: {}", failure.getClass().getSimpleName());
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
    var token = devices.activeToken(delivery.destinationRef());
    if (token.isEmpty()) {
      deliveries.finish(deliveryId, Status.FAILED, "NO_DESTINATION");
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "NO_DESTINATION")
          .log("Device is not active delivery_id={}", deliveryId);
      return;
    }
    var template = templates.findActiveTemplate(delivery.templateCode(), CHANNEL, LANGUAGE);
    if (template.isEmpty()) {
      deliveries.finish(deliveryId, Status.FAILED, "TEMPLATE_NOT_FOUND");
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "TEMPLATE_NOT_FOUND")
          .log("No FCM template for template_code={}", delivery.templateCode());
      return;
    }
    FcmDispatcher.Attempt result;
    try {
      result =
          dispatcher.send(
              new FcmDispatcher.Message(
                  deliveryId,
                  token.get(),
                  template.get().renderTitle(delivery.variables()),
                  template.get().renderBody(delivery.variables())));
    } catch (RuntimeException failure) {
      // The request may have left: never resend.
      deliveries.finish(deliveryId, Status.UNKNOWN, "DISPATCH_ERROR");
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "DISPATCH_ERROR")
          .log("FCM dispatch raised {}", failure.getClass().getSimpleName());
      return;
    }
    switch (result.outcome()) {
      case SENT -> {
        deliveries.finish(deliveryId, Status.SENT, null);
        LOG.atInfo()
            .addKeyValue("operation", OPERATION)
            .addKeyValue("duration_ms", millisSince(started))
            .log("FCM delivery sent delivery_id={}", deliveryId);
      }
      case INVALID_TOKEN -> {
        devices.disable(delivery.destinationRef());
        deliveries.finish(deliveryId, Status.FAILED, "INVALID_TOKEN");
        LOG.atWarn()
            .addKeyValue("operation", OPERATION)
            .addKeyValue("error_code", "INVALID_TOKEN")
            .log("FCM rejected the device token; device disabled delivery_id={}", deliveryId);
      }
      case FAILED -> {
        deliveries.finish(deliveryId, Status.FAILED, reason(result));
        LOG.atWarn()
            .addKeyValue("operation", OPERATION)
            .addKeyValue("error_code", reason(result))
            .log("FCM delivery failed delivery_id={}", deliveryId);
      }
      case RETRY_NOT_SENT -> {
        if (delivery.attempts() >= MAX_ATTEMPTS) {
          deliveries.finish(deliveryId, Status.FAILED, "RETRIES_EXHAUSTED");
          LOG.atError()
              .addKeyValue("operation", OPERATION)
              .addKeyValue("error_code", "RETRIES_EXHAUSTED")
              .log("FCM delivery gave up delivery_id={}", deliveryId);
        } else {
          deliveries.finish(deliveryId, Status.PENDING, reason(result));
          LOG.atWarn()
              .addKeyValue("operation", OPERATION)
              .addKeyValue("error_code", reason(result))
              .log("FCM delivery will be retried delivery_id={}", deliveryId);
        }
      }
      case UNKNOWN -> {
        deliveries.finish(deliveryId, Status.UNKNOWN, reason(result));
        LOG.atWarn()
            .addKeyValue("operation", OPERATION)
            .addKeyValue("error_code", reason(result))
            .log("FCM delivery outcome unknown, not resent delivery_id={}", deliveryId);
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
          .addKeyValue("operation", "fcm_sweep")
          .log("Swept {} pending FCM deliveries", stale.size());
    }
    return stale.size();
  }

  private static String reason(FcmDispatcher.Attempt attempt) {
    return attempt.reasonCode() == null ? attempt.outcome().name() : attempt.reasonCode();
  }

  private static long millisSince(long startedNanos) {
    return (System.nanoTime() - startedNanos) / 1_000_000;
  }
}
