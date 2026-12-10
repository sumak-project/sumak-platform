package ec.gob.sumak.config.application.port;

/** No authorization decision could be obtained, so the request must be refused. */
public final class CallerAuthorityUnavailableException extends RuntimeException {
  public CallerAuthorityUnavailableException() {
    super("caller authority is unavailable");
  }
}
