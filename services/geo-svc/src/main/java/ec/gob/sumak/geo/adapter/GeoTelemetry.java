package ec.gob.sumak.geo.adapter;

import ec.gob.sumak.observability.ServiceTelemetry;
import ec.gob.sumak.observability.SumakObservability;
import io.opentelemetry.api.OpenTelemetry;

/**
 * Tracing helper of the adapters (ADR-0008); the behaviour is shared in {@link ServiceTelemetry}.
 * Without an explicit {@link SumakObservability} the helper is a no-op, so unit tests and the
 * migration job need no collector.
 */
public final class GeoTelemetry extends ServiceTelemetry {
  public static final String SERVICE_NAME = "geo-svc";
  private static final GeoTelemetry DISABLED = new GeoTelemetry(OpenTelemetry.noop(), true);

  /** {@code noop} (urna mode or no SDK) never writes trace ids to the MDC. */
  public GeoTelemetry(OpenTelemetry openTelemetry, boolean noop) {
    super(SERVICE_NAME, openTelemetry, noop);
  }

  public static GeoTelemetry of(SumakObservability observability) {
    return new GeoTelemetry(observability.openTelemetry(), observability.isNoop());
  }

  public static GeoTelemetry noop() {
    return DISABLED;
  }
}
