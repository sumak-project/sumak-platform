package ec.gob.sumak.resilience;

import java.time.Duration;

/** The operation did not finish within the configured timeout and was interrupted. */
public class OperationTimeoutException extends ResilienceException {
  private static final long serialVersionUID = 1L;

  public OperationTimeoutException(String name, Duration timeout) {
    super("Operation '" + name + "' exceeded timeout of " + timeout.toMillis() + " ms");
  }
}
