package ec.gob.sumak.citizen.application.port;

/** Another writer changed the profile first (optimistic row version); never retried blindly. */
public final class StaleProfileException extends RuntimeException {
  public StaleProfileException() {
    super("profile row version is stale");
  }
}
