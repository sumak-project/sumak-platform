package ec.gob.sumak.incident.application;

/** idempotency key reused with another report. */
public class IdempotencyConflictException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public IdempotencyConflictException() {
    super("idempotency key reused with another report");
  }
}
