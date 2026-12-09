package ec.gob.sumak.notification.application.port;

import java.util.UUID;

/** Cancels external deliveries that were not sent yet (table {@code notification_delivery}). */
public interface DeliveryCanceller {
  /**
   * Moves every PENDING external (FCM and Telegram) delivery of the recipient to CANCELLED, so no
   * claim, sweep or queued task can send it. Deliveries already claimed (UNKNOWN) or finished stay
   * as they are, and in-app notifications are untouched. Idempotent.
   *
   * @return how many deliveries were cancelled now
   */
  int cancelPending(UUID recipientRef);
}
