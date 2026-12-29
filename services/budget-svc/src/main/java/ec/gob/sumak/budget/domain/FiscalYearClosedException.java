package ec.gob.sumak.budget.domain;

/** RF-BUDG-15: a closed fiscal year is immutable. */
public class FiscalYearClosedException extends RuntimeException {
  public FiscalYearClosedException() {
    super("fiscal year is closed");
  }
}
