package ec.gob.sumak.config.application;

/** An age threshold update that breaks a rule. Nothing was written. */
public final class AgeThresholdUpdateRejectedException extends RuntimeException {
  public enum Reason {
    BOUNDS_NOT_CONFIGURED,
    AGE_OUT_OF_BOUNDS,
    INCOMPLETE_FIRST_PUBLICATION,
    EFFECTIVE_FROM_IN_PAST
  }

  private final Reason reason;

  public AgeThresholdUpdateRejectedException(Reason reason) {
    super("age threshold update rejected: " + reason);
    this.reason = reason;
  }

  public Reason reason() {
    return reason;
  }
}
