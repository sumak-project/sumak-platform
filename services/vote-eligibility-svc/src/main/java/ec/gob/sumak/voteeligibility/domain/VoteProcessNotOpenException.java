package ec.gob.sumak.voteeligibility.domain;

/** A close was requested on a process that is not OPEN. */
public final class VoteProcessNotOpenException extends VoteProcessStateException {
  public VoteProcessNotOpenException(String rule) {
    super(rule);
  }
}
