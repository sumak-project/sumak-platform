package ec.gob.sumak.voteeligibility.application.port;

/** The vote-eligibility database failed. The cause never reaches a caller. */
public class VoteStoreException extends RuntimeException {
  public VoteStoreException(Throwable cause) {
    super("vote-eligibility store failure", cause);
  }
}
