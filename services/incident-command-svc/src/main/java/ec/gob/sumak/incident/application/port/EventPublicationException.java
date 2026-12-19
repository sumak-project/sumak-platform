package ec.gob.sumak.incident.application.port;

/** The broker did not acknowledge the event. */
public class EventPublicationException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public EventPublicationException(String message, Throwable cause) {
    super(message, cause);
  }
}
