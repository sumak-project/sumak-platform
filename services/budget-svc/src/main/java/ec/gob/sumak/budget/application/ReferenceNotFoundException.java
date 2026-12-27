package ec.gob.sumak.budget.application;

/** A referenced entity does not exist. The kind is a fixed value, never user input. */
public class ReferenceNotFoundException extends RuntimeException {
  public enum Kind {
    FISCAL_YEAR,
    BUDGET_VERSION,
    PROGRAM,
    FUNDING_SOURCE,
    CLASSIFIER_ITEM
  }

  private final Kind kind;

  public ReferenceNotFoundException(Kind kind) {
    super(kind + " not found");
    this.kind = kind;
  }

  public Kind kind() {
    return kind;
  }
}
