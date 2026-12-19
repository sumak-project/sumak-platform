package ec.gob.sumak.works.application.port;

public class EventPublicationException extends RuntimeException {
  public EventPublicationException(String message, Throwable cause) {
    super(message, cause);
  }
}
