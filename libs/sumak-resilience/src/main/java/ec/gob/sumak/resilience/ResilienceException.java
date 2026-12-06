package ec.gob.sumak.resilience;

/** Base type of failures raised by the policies themselves (never by the wrapped operation). */
public class ResilienceException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public ResilienceException(String message) {
    super(message);
  }

  public ResilienceException(String message, Throwable cause) {
    super(message, cause);
  }
}
