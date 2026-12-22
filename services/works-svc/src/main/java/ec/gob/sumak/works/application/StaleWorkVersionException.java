package ec.gob.sumak.works.application;

public class StaleWorkVersionException extends RuntimeException {
  public StaleWorkVersionException() {
    super("expected version is stale");
  }
}
