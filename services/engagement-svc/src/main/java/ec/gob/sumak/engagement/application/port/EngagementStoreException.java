package ec.gob.sumak.engagement.application.port;

/** The engagement database failed. The cause never reaches a caller. */
public class EngagementStoreException extends RuntimeException {
  public EngagementStoreException(Throwable cause) {
    super("engagement store failure", cause);
  }
}
