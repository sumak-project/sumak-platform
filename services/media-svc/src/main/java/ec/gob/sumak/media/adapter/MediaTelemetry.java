package ec.gob.sumak.media.adapter;

import ec.gob.sumak.observability.ServiceTelemetry;
import ec.gob.sumak.observability.SumakObservability;
import io.opentelemetry.api.OpenTelemetry;

/**
 * Tracing helper of the adapters (ADR-0008); the behaviour is shared in {@link ServiceTelemetry}.
 * Without an explicit {@link SumakObservability} the helper is a no-op, so unit tests and the
 * migration job need no collector.
 */
public final class MediaTelemetry extends ServiceTelemetry {
  public static final String SERVICE_NAME = "media-svc";
  private static final MediaTelemetry DISABLED = new MediaTelemetry(OpenTelemetry.noop(), true);

  /** {@code noop} (urna mode or no SDK) never writes trace ids to the MDC. */
  public MediaTelemetry(OpenTelemetry openTelemetry, boolean noop) {
    super(SERVICE_NAME, openTelemetry, noop);
  }

  public static MediaTelemetry of(SumakObservability observability) {
    return new MediaTelemetry(observability.openTelemetry(), observability.isNoop());
  }

  public static MediaTelemetry noop() {
    return DISABLED;
  }
}
