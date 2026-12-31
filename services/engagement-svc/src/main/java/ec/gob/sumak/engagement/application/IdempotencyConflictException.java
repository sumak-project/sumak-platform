package ec.gob.sumak.engagement.application;

/** The request key was already used with different content. */
public class IdempotencyConflictException extends RuntimeException {
  public IdempotencyConflictException() {
    super("request key was already used with different content");
  }
}
