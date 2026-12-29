package ec.gob.sumak.citizen.adapter;

import ec.gob.sumak.observability.ServiceTelemetry;
import ec.gob.sumak.observability.SumakObservability;
import io.opentelemetry.api.OpenTelemetry;

/**
 * Tracing helper of the adapters (ADR-0008); the behaviour is shared in {@link ServiceTelemetry}.
 * Without an explicit {@link SumakObservability} the helper is a no-op, so unit tests and the
 * migration job need no collector.
 */
public final class CitizenTelemetry extends ServiceTelemetry {
  public static final String SERVICE_NAME = "citizen-profile-svc";
  private static final CitizenTelemetry DISABLED = new CitizenTelemetry(OpenTelemetry.noop(), true);

  /** {@code noop} (urna mode or no SDK) never writes trace ids to the MDC. */
  public CitizenTelemetry(OpenTelemetry openTelemetry, boolean noop) {
    super(SERVICE_NAME, openTelemetry, noop);
  }

  public static CitizenTelemetry of(SumakObservability observability) {
    return new CitizenTelemetry(observability.openTelemetry(), observability.isNoop());
  }

  public static CitizenTelemetry noop() {
    return DISABLED;
  }
}
