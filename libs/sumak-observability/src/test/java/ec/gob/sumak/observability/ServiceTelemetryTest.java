package ec.gob.sumak.observability;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ServiceTelemetryTest {
  @Test
  void recordsSpansUnderTheServiceInstrumentationName() {
    var exporter = InMemorySpanExporter.create();
    var provider =
        SdkTracerProvider.builder().addSpanProcessor(SimpleSpanProcessor.create(exporter)).build();
    var telemetry =
        new ServiceTelemetry(
            "synthetic-svc", OpenTelemetrySdk.builder().setTracerProvider(provider).build(), false);

    var span = telemetry.start("operation", SpanKind.INTERNAL, null);
    ServiceTelemetry.fail(span, new IllegalStateException("secret"));
    span.end();

    var data = exporter.getFinishedSpanItems().get(0);
    assertThat(data.getInstrumentationScopeInfo().getName())
        .isEqualTo("ec.gob.sumak.synthetic-svc");
    assertThat(data.getStatus().getStatusCode())
        .isEqualTo(io.opentelemetry.api.trace.StatusCode.ERROR);
    assertThat(data.getAttributes().asMap().values()).doesNotContain("secret");
  }

  @Test
  void injectsNothingAndStartsWithoutParentWhenNoop() {
    var telemetry = new ServiceTelemetry("synthetic-svc", OpenTelemetry.noop(), true);
    var seen = new java.util.HashMap<String, String>();

    var span = telemetry.start("operation", SpanKind.SERVER, Map.of("traceparent", "00-x-y-01"));
    telemetry.inject(seen::put);
    span.end();

    assertThat(seen).isEmpty();
  }
}
