package ec.gob.sumak.ballot.application.port;

/** The ballot database failed. The cause never reaches a caller. */
public class BallotStoreException extends RuntimeException {
  public BallotStoreException(Throwable cause) {
    super("ballot store failure", cause);
  }
}
