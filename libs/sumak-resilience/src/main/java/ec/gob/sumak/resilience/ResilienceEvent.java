package ec.gob.sumak.resilience;

/** Low-cardinality event vocabulary used for span events and the metric label {@code event}. */
public enum ResilienceEvent {
  RETRY_ATTEMPT,
  RETRY_EXHAUSTED,
  CIRCUIT_OPENED,
  CIRCUIT_HALF_OPEN,
  CIRCUIT_CLOSED,
  CIRCUIT_REJECTED,
  TIMEOUT
}
