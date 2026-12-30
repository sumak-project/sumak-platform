package ec.gob.sumak.voteeligibility.application;

/** The row version the caller expected is not the current one. */
public class VersionConflictException extends RuntimeException {
  public VersionConflictException() {
    super("vote process version conflict");
  }
}
