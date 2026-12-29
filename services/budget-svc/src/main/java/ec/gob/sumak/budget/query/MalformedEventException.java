package ec.gob.sumak.budget.query;

/** The record is not a valid {@code BudgetPublished}; the message never echoes record content. */
public final class MalformedEventException extends Exception {
  private static final long serialVersionUID = 1L;

  public MalformedEventException(String message) {
    super(message);
  }
}
