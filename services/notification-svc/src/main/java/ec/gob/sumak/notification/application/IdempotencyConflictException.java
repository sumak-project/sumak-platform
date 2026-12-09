package ec.gob.sumak.notification.application;

/** The same command id arrived with different content. */
public final class IdempotencyConflictException extends RuntimeException {
  public IdempotencyConflictException() {
    super("command id reused with a different request");
  }
}
