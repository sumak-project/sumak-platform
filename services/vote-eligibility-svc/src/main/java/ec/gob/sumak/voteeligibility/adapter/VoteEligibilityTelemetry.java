package ec.gob.sumak.voteeligibility.adapter;

import ec.gob.sumak.observability.ServiceTelemetry;
import ec.gob.sumak.observability.SumakObservability;
import io.opentelemetry.api.OpenTelemetry;

/**
 * Tracing helper of the adapters (ADR-0008); the behaviour is shared in {@link ServiceTelemetry}.
 * Without an explicit {@link SumakObservability} the helper is a no-op, so unit tests and the
 * migration job need no collector.
 */
public final class VoteEligibilityTelemetry extends ServiceTelemetry {
  public static final String SERVICE_NAME = "vote-eligibility-svc";
  private static final VoteEligibilityTelemetry DISABLED =
      new VoteEligibilityTelemetry(OpenTelemetry.noop(), true);

  /** {@code noop} (urna mode or no SDK) never writes trace ids to the MDC. */
  public VoteEligibilityTelemetry(OpenTelemetry openTelemetry, boolean noop) {
    super(SERVICE_NAME, openTelemetry, noop);
  }

  public static VoteEligibilityTelemetry of(SumakObservability observability) {
    return new VoteEligibilityTelemetry(observability.openTelemetry(), observability.isNoop());
  }

  public static VoteEligibilityTelemetry noop() {
    return DISABLED;
  }
}
