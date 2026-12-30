package ec.gob.sumak.voteeligibility.application;

/** The process does not exist. */
public class VoteProcessNotFoundException extends RuntimeException {
  public VoteProcessNotFoundException() {
    super("vote process not found");
  }
}
