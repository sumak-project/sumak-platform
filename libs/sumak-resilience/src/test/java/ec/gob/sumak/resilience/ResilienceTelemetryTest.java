package ec.gob.sumak.resilience;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.observability.ObservabilityConfig;
import ec.gob.sumak.observability.SumakObservability;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ResilienceTelemetryTest {
  @Test
  void recordsCounterAndSpanEventThroughTheOtelApiOnly() {
    InMemorySpanExporter spans = InMemorySpanExporter.create();
    InMemoryMetricReader metrics = InMemoryMetricReader.create();
    OpenTelemetrySdk otel =
        OpenTelemetrySdk.builder()
            .setTracerProvider(
                SdkTracerProvider.builder()
                    .addSpanProcessor(SimpleSpanProcessor.create(spans))
                    .build())
            .setMeterProvider(SdkMeterProvider.builder().registerMetricReader(metrics).build())
            .build();
    ResilienceTelemetry telemetry = ResilienceTelemetry.of(otel);
    MutableClock clock = new MutableClock();
    CircuitBreaker breaker =
        new CircuitBreaker(
            "dep",
            new CircuitBreakerConfig(1, Duration.ofSeconds(1), 1, t -> true),
            clock,
            telemetry);
    Tracer tracer = otel.getTracer("test");
    Span span = tracer.spanBuilder("op").startSpan();
    try (Scope ignored = span.makeCurrent()) {
      try {
        breaker.execute(
            () -> {
              throw new IllegalStateException("x");
            });
      } catch (IllegalStateException expected) {
        // opens the circuit
      }
    } finally {
      span.end();
    }
    assertThat(telemetry.isEnabled()).isTrue();
    assertThat(spans.getFinishedSpanItems().get(0).getEvents())
        .extracting(e -> e.getName())
        .contains("resilience.circuit_opened");
    assertThat(metrics.collectAllMetrics())
        .anyMatch(m -> m.getName().equals("sumak.resilience.events"));
  }

  @Test
  void urnaModeEmitsNothing() {
    SumakObservability urna =
        SumakObservability.create(ObservabilityConfig.fromEnv(Map.of(), "svc").asUrna());
    assertThat(ResilienceTelemetry.of(urna)).isSameAs(ResilienceTelemetry.noop());
    assertThat(ResilienceTelemetry.noop().isEnabled()).isFalse();
    assertThat(ResilienceTelemetry.of((SumakObservability) null).isEnabled()).isFalse();
  }

  @Test
  void standardObservabilityEnablesTelemetry() {
    try (SumakObservability obs =
        SumakObservability.create(ObservabilityConfig.fromEnv(Map.of(), "svc"))) {
      assertThat(ResilienceTelemetry.of(obs).isEnabled()).isTrue();
    }
  }
}
