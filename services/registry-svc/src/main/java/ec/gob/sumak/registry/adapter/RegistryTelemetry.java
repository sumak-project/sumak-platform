package ec.gob.sumak.registry.adapter;

import ec.gob.sumak.observability.ServiceTelemetry;
import ec.gob.sumak.observability.SumakObservability;
import io.opentelemetry.api.OpenTelemetry;

/**
 * Tracing helper of the adapters (ADR-0008); the behaviour is shared in {@link ServiceTelemetry}.
 * Without an explicit {@link SumakObservability} the helper is a no-op, so unit tests and the
 * migration job need no collector.
 */
public final class RegistryTelemetry extends ServiceTelemetry {
  public static final String SERVICE_NAME = "registry-svc";
  private static final RegistryTelemetry DISABLED =
      new RegistryTelemetry(OpenTelemetry.noop(), true);

  /** {@code noop} (urna mode or no SDK) never writes trace ids to the MDC. */
  public RegistryTelemetry(OpenTelemetry openTelemetry, boolean noop) {
    super(SERVICE_NAME, openTelemetry, noop);
  }

  public static RegistryTelemetry of(SumakObservability observability) {
    return new RegistryTelemetry(observability.openTelemetry(), observability.isNoop());
  }

  public static RegistryTelemetry noop() {
    return DISABLED;
  }
}
