package ec.gob.sumak.ballot.application;

/** The command id was already used with different content. */
public class IdempotencyConflictException extends RuntimeException {
  public IdempotencyConflictException() {
    super("idempotency conflict");
  }
}
