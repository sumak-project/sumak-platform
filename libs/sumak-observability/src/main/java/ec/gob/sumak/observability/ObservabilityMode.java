package ec.gob.sumak.observability;

/** Operating mode. {@link #URNA} is a hard no-op: no spans, no exporter, no propagation. */
public enum ObservabilityMode {
  STANDARD,
  URNA
}
