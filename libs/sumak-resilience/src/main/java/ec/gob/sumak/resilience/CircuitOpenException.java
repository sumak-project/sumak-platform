package ec.gob.sumak.resilience;

/** The circuit breaker rejected the call without invoking the operation. Never retried. */
public class CircuitOpenException extends ResilienceException {
  private static final long serialVersionUID = 1L;

  public CircuitOpenException(String name) {
    super("Circuit breaker '" + name + "' is not accepting calls");
  }
}
