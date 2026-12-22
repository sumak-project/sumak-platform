package ec.gob.sumak.incident.application.port;

/** The store is unavailable or failed; the message carries no SQL or values. */
public class IncidentStoreException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public IncidentStoreException(Throwable cause) {
    super("incident store operation failed", cause);
  }
}
