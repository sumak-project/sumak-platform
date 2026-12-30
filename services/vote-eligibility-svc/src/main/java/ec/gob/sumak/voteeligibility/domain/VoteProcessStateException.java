package ec.gob.sumak.voteeligibility.domain;

/** A transition is not allowed from the current status. The message names the rule only. */
public class VoteProcessStateException extends RuntimeException {
  public VoteProcessStateException(String rule) {
    super(rule);
  }
}
