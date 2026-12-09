package ec.gob.sumak.config.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class ConfigTelemetryTest {
  private static final String TRACE = "0af7651916cd43dd8448eb211c80319c";
  private static final String PARENT = "00-" + TRACE + "-b7ad6b7169203331-01";

  @Test
  void spanIsExportedAndMdcCarriesTraceAndSpanIdsOnlyInsideTheScope() {
    try (var fixture = new TestTelemetry()) {
      var span = fixture.telemetry.start("op", SpanKind.INTERNAL, null);
      try (var scope = fixture.telemetry.mdc(span)) {
        assertThat(MDC.get("trace_id")).isEqualTo(span.getSpanContext().getTraceId());
        assertThat(MDC.get("span_id")).isEqualTo(span.getSpanContext().getSpanId());
      } finally {
        span.end();
      }
      assertThat(MDC.get("trace_id")).isNull();
      assertThat(MDC.get("span_id")).isNull();
      assertThat(fixture.exporter.getFinishedSpanItems())
          .singleElement()
          .satisfies(data -> assertThat(data.getName()).isEqualTo("op"));
    }
  }

  @Test
  void remoteParentIsHonouredAndInjectionPropagatesTheCurrentSpan() {
    try (var fixture = new TestTelemetry()) {
      var span = fixture.telemetry.start("child", SpanKind.SERVER, Map.of("traceparent", PARENT));
      var injected = new AtomicReference<String>();
      try (var current = span.makeCurrent()) {
        fixture.telemetry.inject(
            (name, value) -> {
              if (name.equals("traceparent")) {
                injected.set(value);
              }
            });
      } finally {
        span.end();
      }
      var data = fixture.exporter.getFinishedSpanItems().getFirst();
      assertThat(data.getTraceId()).isEqualTo(TRACE);
      assertThat(data.getParentSpanId()).isEqualTo("b7ad6b7169203331");
      assertThat(injected.get()).contains(TRACE).contains(data.getSpanId());
    }
  }

  @Test
  void failureMarksErrorWithClassNameOnly() {
    try (var fixture = new TestTelemetry()) {
      var span = fixture.telemetry.start("op", SpanKind.INTERNAL, null);
      ConfigTelemetry.fail(span, new IllegalStateException("secret-looking message"));
      span.end();
      var data = fixture.exporter.getFinishedSpanItems().getFirst();
      assertThat(data.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
      assertThat(data.getAttributes().toString()).doesNotContain("secret-looking");
    }
  }

  @Test
  void noopNeverWritesTraceIdsToTheMdc() {
    var telemetry = ConfigTelemetry.noop();
    var span = telemetry.start("op", SpanKind.INTERNAL, null);
    try (var scope = telemetry.mdc(span)) {
      assertThat(MDC.get("trace_id")).isNull();
      assertThat(MDC.get("span_id")).isNull();
    } finally {
      span.end();
    }
  }
}
