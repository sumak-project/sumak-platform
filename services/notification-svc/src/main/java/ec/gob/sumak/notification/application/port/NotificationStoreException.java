package ec.gob.sumak.notification.application.port;

/** The store failed technically (connection, timeout, SQL). Retryable for idempotent work. */
public final class NotificationStoreException extends RuntimeException {
  public NotificationStoreException(String message, Throwable cause) {
    super(message, cause);
  }
}
