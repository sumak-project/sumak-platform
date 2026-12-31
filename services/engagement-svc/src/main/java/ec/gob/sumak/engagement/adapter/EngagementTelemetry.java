package ec.gob.sumak.engagement.adapter;

import ec.gob.sumak.observability.ServiceTelemetry;
import ec.gob.sumak.observability.SumakObservability;
import io.opentelemetry.api.OpenTelemetry;

/**
 * Tracing helper of the adapters (ADR-0008); the behaviour is shared in {@link ServiceTelemetry}.
 * Without an explicit {@link SumakObservability} the helper is a no-op, so unit tests and the
 * migration job need no collector.
 */
public final class EngagementTelemetry extends ServiceTelemetry {
  public static final String SERVICE_NAME = "engagement-svc";
  private static final EngagementTelemetry DISABLED =
      new EngagementTelemetry(OpenTelemetry.noop(), true);

  /** {@code noop} (urna mode or no SDK) never writes trace ids to the MDC. */
  public EngagementTelemetry(OpenTelemetry openTelemetry, boolean noop) {
    super(SERVICE_NAME, openTelemetry, noop);
  }

  public static EngagementTelemetry of(SumakObservability observability) {
    return new EngagementTelemetry(observability.openTelemetry(), observability.isNoop());
  }

  public static EngagementTelemetry noop() {
    return DISABLED;
  }
}
