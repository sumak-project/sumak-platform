package ec.gob.sumak.config.application.port;

/** The caller was rejected. The message never carries token content or identifiers. */
public final class CallerRejectedException extends RuntimeException {
  public enum Reason {
    UNAUTHENTICATED,
    PERMISSION_DENIED
  }

  private final Reason reason;

  public CallerRejectedException(Reason reason) {
    super(reason.name());
    this.reason = reason;
  }

  public Reason reason() {
    return reason;
  }
}
