package ec.gob.sumak.resilience;

/** All attempts failed; the last failure is the cause. */
public class RetriesExhaustedException extends ResilienceException {
  private static final long serialVersionUID = 1L;

  private final int attempts;

  public RetriesExhaustedException(String name, int attempts, Throwable last) {
    super("Operation '" + name + "' failed after " + attempts + " attempts", last);
    this.attempts = attempts;
  }

  public int attempts() {
    return attempts;
  }
}
