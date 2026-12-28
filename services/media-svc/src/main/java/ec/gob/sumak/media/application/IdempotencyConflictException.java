package ec.gob.sumak.media.application;

/** The command id was used before with other content. */
public class IdempotencyConflictException extends RuntimeException {
  public IdempotencyConflictException() {
    super("command id already used with other content");
  }
}
