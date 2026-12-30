package ec.gob.sumak.ballot.domain;

/** A snapshot violates an invariant. The message names the rule, never a stored value. */
public class InvalidSnapshotException extends RuntimeException {
  public InvalidSnapshotException(String rule) {
    super(rule);
  }
}
