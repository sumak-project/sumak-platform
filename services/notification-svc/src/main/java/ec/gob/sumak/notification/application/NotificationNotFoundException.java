package ec.gob.sumak.notification.application;

/** The notification does not exist or belongs to another recipient (never distinguished). */
public final class NotificationNotFoundException extends RuntimeException {
  public NotificationNotFoundException() {
    super("notification not found");
  }
}
