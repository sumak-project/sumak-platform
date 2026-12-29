package ec.gob.sumak.incident.adapter;

import ec.gob.sumak.observability.ServiceTelemetry;
import ec.gob.sumak.observability.SumakObservability;
import io.opentelemetry.api.OpenTelemetry;

/**
 * Tracing helper of the adapters (ADR-0008); the behaviour is shared in {@link ServiceTelemetry}.
 * Without an explicit {@link SumakObservability} the helper is a no-op, so unit tests and the
 * migration job need no collector.
 */
public final class IncidentTelemetry extends ServiceTelemetry {
  public static final String SERVICE_NAME = "incident-svc";
  private static final IncidentTelemetry DISABLED =
      new IncidentTelemetry(OpenTelemetry.noop(), true);

  /** {@code noop} (urna mode or no SDK) never writes trace ids to the MDC. */
  public IncidentTelemetry(OpenTelemetry openTelemetry, boolean noop) {
    super(SERVICE_NAME, openTelemetry, noop);
  }

  public static IncidentTelemetry of(SumakObservability observability) {
    return new IncidentTelemetry(observability.openTelemetry(), observability.isNoop());
  }

  public static IncidentTelemetry noop() {
    return DISABLED;
  }
}
