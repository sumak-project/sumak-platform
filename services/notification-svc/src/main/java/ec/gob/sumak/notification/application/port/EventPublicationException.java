package ec.gob.sumak.notification.application.port;

/** The broker did not acknowledge the event; the relay keeps it pending. */
public final class EventPublicationException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public EventPublicationException(String message, Throwable cause) {
    super(message, cause);
  }
}
