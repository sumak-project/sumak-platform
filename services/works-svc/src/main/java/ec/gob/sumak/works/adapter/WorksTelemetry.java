package ec.gob.sumak.works.adapter;

import ec.gob.sumak.observability.ServiceTelemetry;
import ec.gob.sumak.observability.SumakObservability;
import io.opentelemetry.api.OpenTelemetry;

/**
 * Tracing helper of the adapters (ADR-0008); the behaviour is shared in {@link ServiceTelemetry}.
 * Without an explicit {@link SumakObservability} the helper is a no-op, so unit tests and the
 * migration job need no collector.
 */
public final class WorksTelemetry extends ServiceTelemetry {
  public static final String SERVICE_NAME = "works-svc";
  private static final WorksTelemetry DISABLED = new WorksTelemetry(OpenTelemetry.noop(), true);

  /** {@code noop} (urna mode or no SDK) never writes trace ids to the MDC. */
  public WorksTelemetry(OpenTelemetry openTelemetry, boolean noop) {
    super(SERVICE_NAME, openTelemetry, noop);
  }

  public static WorksTelemetry of(SumakObservability observability) {
    return new WorksTelemetry(observability.openTelemetry(), observability.isNoop());
  }

  public static WorksTelemetry noop() {
    return DISABLED;
  }
}
