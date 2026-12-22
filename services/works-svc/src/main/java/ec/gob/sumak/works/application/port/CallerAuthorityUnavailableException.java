package ec.gob.sumak.works.application.port;

public class CallerAuthorityUnavailableException extends RuntimeException {
  public CallerAuthorityUnavailableException() {
    super("no authorization decision is available");
  }
}
