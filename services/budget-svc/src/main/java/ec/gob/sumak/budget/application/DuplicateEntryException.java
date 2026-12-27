package ec.gob.sumak.budget.application;

/** The fiscal year, code or line key already exists. */
public class DuplicateEntryException extends RuntimeException {
  public DuplicateEntryException() {
    super("entry already exists");
  }
}
