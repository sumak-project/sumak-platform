package ec.gob.sumak.notification.application.port;

/** A concurrent writer won (unique key or optimistic row version); never retried blindly. */
public final class StaleNotificationException extends RuntimeException {
  public StaleNotificationException() {
    super("concurrent write detected");
  }
}
