package ec.gob.sumak.works.application;

public class IdempotencyConflictException extends RuntimeException {
  public IdempotencyConflictException() {
    super("command id was already used for a different request");
  }
}
