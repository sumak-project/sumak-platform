package ec.gob.sumak.citizen.application;

/** The commandId was already used with different content. The message never echoes values. */
public final class IdempotencyConflictException extends RuntimeException {
  public IdempotencyConflictException() {
    super("command id was already used with a different request");
  }
}
