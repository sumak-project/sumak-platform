package ec.gob.sumak.budget.domain;

/** Only a draft budget version can be edited or published. */
public class BudgetVersionNotDraftException extends RuntimeException {
  public BudgetVersionNotDraftException() {
    super("budget version is not a draft");
  }
}
