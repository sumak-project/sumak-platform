package ec.gob.sumak.budget.application;

public class StaleVersionException extends RuntimeException {
  public StaleVersionException() {
    super("expected version is stale");
  }
}
