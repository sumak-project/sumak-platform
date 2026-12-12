package ec.gob.sumak.notification.application;

/** The store could not serve the request (technical failure, retries exhausted or circuit open). */
public final class NotificationUnavailableException extends RuntimeException {
  public NotificationUnavailableException(Throwable cause) {
    super("notification store unavailable", cause);
  }
}
