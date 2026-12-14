package ec.gob.sumak.notification.application.port;

import ec.gob.sumak.notification.application.port.DeliveryStore.Status;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Delivery state machine of the FCM channel (table {@code notification_delivery}, channel FCM): one
 * row per (event, device). Same states and claim rule as {@link DeliveryStore}: a claim leaves the
 * row UNKNOWN before the send, so a crash never causes a blind resend.
 */
public interface FcmDeliveryStore {
  /** {@code variables} are the allowed template variables (snake_case, no personal data). */
  record Delivery(
      UUID id,
      UUID eventRef,
      UUID recipientRef,
      UUID destinationRef,
      String templateCode,
      Map<String, String> variables,
      int attempts) {}

  /** False when the (event, destination) delivery already exists. */
  boolean insertPending(Delivery delivery);

  /** Atomically moves PENDING to UNKNOWN/IN_FLIGHT and counts the attempt; empty if not PENDING. */
  Optional<Delivery> claim(UUID deliveryId);

  void finish(UUID deliveryId, Status status, String reasonCode);

  /** FCM PENDING rows not touched since {@code before}. */
  List<UUID> stalePending(Instant before, int limit);
}
