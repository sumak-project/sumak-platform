package ec.gob.sumak.budget.application;

/** A referenced program or funding source belongs to another fiscal year. */
public class ReferenceMismatchException extends RuntimeException {
  public ReferenceMismatchException() {
    super("referenced entry belongs to another fiscal year");
  }
}
