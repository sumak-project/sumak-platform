package ec.gob.sumak.ballot.domain;

/** The ballot set is already sealed; it can neither be sealed again nor reopened. */
public class BallotSetSealedException extends RuntimeException {
  public BallotSetSealedException() {
    super("ballot set is sealed");
  }
}
