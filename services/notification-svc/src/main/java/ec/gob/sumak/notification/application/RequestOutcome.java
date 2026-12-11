package ec.gob.sumak.notification.application;

import java.util.UUID;

/** Result of {@code RequestNotification}: the notification id and whether it was newly created. */
public record RequestOutcome(UUID notificationId, boolean created) {
  public String status() {
    return created ? "CREATED" : "DUPLICATE";
  }
}
