package ec.gob.sumak.budget.application.port;

public class EventPublicationException extends RuntimeException {
  public EventPublicationException(String message, Throwable cause) {
    super(message, cause);
  }
}
