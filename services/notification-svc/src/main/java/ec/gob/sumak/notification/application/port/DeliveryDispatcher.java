package ec.gob.sumak.notification.application.port;

import java.util.UUID;

/**
 * Outbound port that hands a committed PENDING delivery to the work queue. The message carries only
 * the delivery id: the worker reloads the row, so no personal data travels on the broker.
 */
public interface DeliveryDispatcher {
  enum Channel {
    TELEGRAM,
    FCM
  }

  /** Publishes the task and returns once the broker confirmed it; throws when it cannot. */
  void publish(Channel channel, UUID deliveryId);
}
