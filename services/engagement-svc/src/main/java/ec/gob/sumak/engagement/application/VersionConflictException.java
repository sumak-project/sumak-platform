package ec.gob.sumak.engagement.application;

/** The row version the caller expected is not the current one. */
public class VersionConflictException extends RuntimeException {
  public VersionConflictException() {
    super("content version conflict");
  }
}
