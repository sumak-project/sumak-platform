package ec.gob.sumak.ballot.domain;

/** The participation deadline has not passed, so the ballot set cannot be sealed yet. */
public class BallotSetNotClosedException extends RuntimeException {
  public BallotSetNotClosedException() {
    super("ballot set is not closed yet");
  }
}
