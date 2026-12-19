package ec.gob.sumak.incident.application;

/** event cannot be applied. */
public class EventRejectedException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public EventRejectedException() {
    super("event cannot be applied");
  }
}
