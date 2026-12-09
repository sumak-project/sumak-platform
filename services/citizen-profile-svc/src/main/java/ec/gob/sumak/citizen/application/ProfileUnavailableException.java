package ec.gob.sumak.citizen.application;

/**
 * The profile store did not answer within the resilience budget (timeout, retries, open circuit).
 */
public final class ProfileUnavailableException extends RuntimeException {
  public ProfileUnavailableException(Throwable cause) {
    super("profile store unavailable", cause);
  }
}
