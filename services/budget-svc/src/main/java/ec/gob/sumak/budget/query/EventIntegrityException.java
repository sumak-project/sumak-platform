package ec.gob.sumak.budget.query;

/** A permanent defect of an event: it must be quarantined, not retried. */
public final class EventIntegrityException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public EventIntegrityException(String message) {
    super(message);
  }
}
