package ec.gob.sumak.citizen.application.port;

/** The store failed technically (connection, timeout, SQL). Retryable for idempotent reads. */
public final class ProfileStoreException extends RuntimeException {
  public ProfileStoreException(String message, Throwable cause) {
    super(message, cause);
  }
}
