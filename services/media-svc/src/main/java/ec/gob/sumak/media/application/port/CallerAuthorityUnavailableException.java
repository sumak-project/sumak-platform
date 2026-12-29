package ec.gob.sumak.media.application.port;

public class CallerAuthorityUnavailableException extends RuntimeException {
  public CallerAuthorityUnavailableException() {
    super("no authorization decision is available");
  }
}
