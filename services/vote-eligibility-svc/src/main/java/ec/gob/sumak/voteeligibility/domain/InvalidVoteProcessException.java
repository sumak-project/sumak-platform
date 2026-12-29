package ec.gob.sumak.voteeligibility.domain;

/** A domain invariant was violated. The message names the rule, never the offending value. */
public class InvalidVoteProcessException extends RuntimeException {
  public InvalidVoteProcessException(String rule) {
    super(rule);
  }
}
