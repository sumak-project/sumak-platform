package ec.gob.sumak.config.application.port;

public final class EventPublicationException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public EventPublicationException(String message, Throwable cause) {
    super(message, cause);
  }
}
