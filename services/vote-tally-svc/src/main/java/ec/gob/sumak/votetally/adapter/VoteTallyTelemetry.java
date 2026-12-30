package ec.gob.sumak.votetally.adapter;

import ec.gob.sumak.observability.ServiceTelemetry;
import ec.gob.sumak.observability.SumakObservability;
import io.opentelemetry.api.OpenTelemetry;

/**
 * Tracing helper of the adapters (ADR-0008); the behaviour is shared in {@link ServiceTelemetry}.
 * Without an explicit {@link SumakObservability} the helper is a no-op, so unit tests and the
 * migration job need no collector.
 */
public final class VoteTallyTelemetry extends ServiceTelemetry {
  public static final String SERVICE_NAME = "vote-tally-svc";
  private static final VoteTallyTelemetry DISABLED =
      new VoteTallyTelemetry(OpenTelemetry.noop(), true);

  /** {@code noop} (urna mode or no SDK) never writes trace ids to the MDC. */
  public VoteTallyTelemetry(OpenTelemetry openTelemetry, boolean noop) {
    super(SERVICE_NAME, openTelemetry, noop);
  }

  public static VoteTallyTelemetry of(SumakObservability observability) {
    return new VoteTallyTelemetry(observability.openTelemetry(), observability.isNoop());
  }

  public static VoteTallyTelemetry noop() {
    return DISABLED;
  }
}
