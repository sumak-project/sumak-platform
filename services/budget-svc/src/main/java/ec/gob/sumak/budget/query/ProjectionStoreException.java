package ec.gob.sumak.budget.query;

/** The read store failed or timed out: transient, the consumer pauses and retries. */
public final class ProjectionStoreException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public ProjectionStoreException(String message, Throwable cause) {
    super(message, cause);
  }
}
