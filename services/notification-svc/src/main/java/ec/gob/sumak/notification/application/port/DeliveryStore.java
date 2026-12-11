package ec.gob.sumak.notification.application.port;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Delivery state machine (table {@code notification_delivery}): PENDING, then SENT, FAILED, UNKNOWN
 * or CANCELLED (never sent: the account was suspended). A claim moves the row out of PENDING before
 * the send, so a crash during the send leaves UNKNOWN and nothing is ever resent blindly.
 */
public interface DeliveryStore {
  enum Status {
    PENDING,
    SENT,
    FAILED,
    UNKNOWN,
    CANCELLED
  }

  /** {@code variables} are the allowed template variables (snake_case, no personal data). */
  record Delivery(
      UUID id,
      UUID eventRef,
      UUID recipientRef,
      String templateCode,
      Map<String, String> variables,
      int attempts) {}

  /** False when the (event, recipient, channel) delivery already exists. */
  boolean insertPending(Delivery delivery);

  /** Atomically moves PENDING to UNKNOWN/IN_FLIGHT and counts the attempt; empty if not PENDING. */
  Optional<Delivery> claim(UUID deliveryId);

  void finish(UUID deliveryId, Status status, String reasonCode);

  /** PENDING rows not touched since {@code before}. */
  List<UUID> stalePending(Instant before, int limit);
}
