package ec.gob.sumak.votetally.application.port;

/** The vote-tally database failed. The cause never reaches a caller. */
public class TallyStoreException extends RuntimeException {
  public TallyStoreException(Throwable cause) {
    super("tally store failure", cause);
  }
}
