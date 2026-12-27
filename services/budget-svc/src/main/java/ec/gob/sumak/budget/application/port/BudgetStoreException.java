package ec.gob.sumak.budget.application.port;

/** The store cannot answer. The message carries no SQL text or values. */
public class BudgetStoreException extends RuntimeException {
  public BudgetStoreException(Throwable cause) {
    super("budget store unavailable", cause);
  }
}
