package ec.gob.sumak.budget.domain;

/** RF-BUDG-09: paid <= accrued <= committed <= codified does not hold. */
public class BudgetInvariantViolationException extends IllegalArgumentException {
  public BudgetInvariantViolationException() {
    super("amounts must satisfy paid <= accrued <= committed <= codified");
  }
}
