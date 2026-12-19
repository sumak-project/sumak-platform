package ec.gob.sumak.works.application.port;

/** The store cannot answer. The message carries no SQL text or values. */
public class WorkStoreException extends RuntimeException {
  public WorkStoreException(Throwable cause) {
    super("work store unavailable", cause);
  }
}
