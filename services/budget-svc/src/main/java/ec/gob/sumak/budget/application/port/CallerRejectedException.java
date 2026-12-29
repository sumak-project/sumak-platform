package ec.gob.sumak.budget.application.port;

public class CallerRejectedException extends RuntimeException {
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
