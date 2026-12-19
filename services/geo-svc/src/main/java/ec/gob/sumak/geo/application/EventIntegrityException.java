package ec.gob.sumak.geo.application;

/** An event id that was already recorded arrived with other content. */
public class EventIntegrityException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public EventIntegrityException(String message) {
    super(message);
  }
}
