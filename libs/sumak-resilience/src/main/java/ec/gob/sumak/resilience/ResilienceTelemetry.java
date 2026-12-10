package ec.gob.sumak.resilience;

import ec.gob.sumak.observability.SumakObservability;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.LongCounter;
import io.opentelemetry.api.trace.Span;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * OpenTelemetry API bridge (ADR-0008): a counter {@code sumak.resilience.events} and an event on
 * the active span. Only the OTel API is used; the SDK, exporters and backends belong to
 * sumak-observability and the Collector. In urna mode, or with {@link #noop()}, nothing is emitted.
 */
public final class ResilienceTelemetry {
  private static final Logger LOG = LoggerFactory.getLogger(ResilienceTelemetry.class);
  private static final AttributeKey<String> POLICY = AttributeKey.stringKey("policy");
  private static final AttributeKey<String> OPERATION = AttributeKey.stringKey("operation");
  private static final AttributeKey<String> EVENT = AttributeKey.stringKey("event");
  private static final ResilienceTelemetry NOOP = new ResilienceTelemetry(null);

  private final LongCounter counter;

  private ResilienceTelemetry(LongCounter counter) {
    this.counter = counter;
  }

  public static ResilienceTelemetry noop() {
    return NOOP;
  }

  /** Telemetry bound to the shared observability instance; urna (no-op) yields {@link #noop()}. */
  public static ResilienceTelemetry of(SumakObservability observability) {
    if (observability == null || observability.isNoop()) {
      LOG.atDebug()
          .addKeyValue("operation", "resilience_telemetry_init")
          .log("Resilience telemetry disabled (no-op observability or urna mode)");
      return NOOP;
    }
    return of(observability.openTelemetry());
  }

  static ResilienceTelemetry of(OpenTelemetry openTelemetry) {
    LongCounter counter =
        openTelemetry
            .getMeter("ec.gob.sumak.resilience")
            .counterBuilder("sumak.resilience.events")
            .setDescription("Retry, circuit breaker and timeout events")
            .setUnit("{event}")
            .build();
    LOG.atInfo()
        .addKeyValue("operation", "resilience_telemetry_init")
        .log("Resilience telemetry enabled");
    return new ResilienceTelemetry(counter);
  }

  public boolean isEnabled() {
    return counter != null;
  }

  void record(String policy, String operation, ResilienceEvent event) {
    if (counter == null) {
      return;
    }
    try {
      Attributes attributes =
          Attributes.of(POLICY, policy, OPERATION, operation, EVENT, event.name().toLowerCase());
      counter.add(1, attributes);
      Span.current().addEvent("resilience." + event.name().toLowerCase(), attributes);
    } catch (RuntimeException e) {
      // Telemetry must never break the business flow.
      LOG.atWarn()
          .addKeyValue("operation", "resilience_telemetry")
          .log("Could not record resilience event: {}", e.getClass().getName());
    }
  }
}
