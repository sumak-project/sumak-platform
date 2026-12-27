package ec.gob.sumak.budget.adapter;

import ec.gob.sumak.observability.ServiceTelemetry;
import ec.gob.sumak.observability.SumakObservability;
import io.opentelemetry.api.OpenTelemetry;

/**
 * Tracing helper of the adapters (ADR-0008); the behaviour is shared in {@link ServiceTelemetry}.
 * Without an explicit {@link SumakObservability} the helper is a no-op, so unit tests and the
 * migration job need no collector.
 */
public final class BudgetTelemetry extends ServiceTelemetry {
  public static final String SERVICE_NAME = "budget-svc";
  private static final BudgetTelemetry DISABLED = new BudgetTelemetry(OpenTelemetry.noop(), true);

  /** {@code noop} (urna mode or no SDK) never writes trace ids to the MDC. */
  public BudgetTelemetry(OpenTelemetry openTelemetry, boolean noop) {
    super(SERVICE_NAME, openTelemetry, noop);
  }

  public static BudgetTelemetry of(SumakObservability observability) {
    return new BudgetTelemetry(observability.openTelemetry(), observability.isNoop());
  }

  public static BudgetTelemetry noop() {
    return DISABLED;
  }
}
