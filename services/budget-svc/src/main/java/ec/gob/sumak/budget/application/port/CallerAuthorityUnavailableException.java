package ec.gob.sumak.budget.application.port;

public class CallerAuthorityUnavailableException extends RuntimeException {
  public CallerAuthorityUnavailableException() {
    super("no authorization decision is available");
  }
}
