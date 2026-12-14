package ec.gob.sumak.observability;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Synthetic sensitive values are assembled at runtime so no secret-looking literal is committed.
 */
class SpanSanitizationTest {
  private static final String JWT =
      "eyJ" + "hbGciOiJIUzI1NiJ9" + "." + "eyJzdWIiOiJ4In0" + ".sig_x";
  private static final String CEDULA = "17" + "12345678";
  private static final String PRESIGNED =
      "https://bucket.example/photo.jpg?X-Amz-" + "Signature=" + "abc123&X-Amz-Expires=60";

  private SpanData export(java.util.function.Consumer<Span> body) {
    InMemorySpanExporter exporter = InMemorySpanExporter.create();
    try (SumakObservability obs =
        SumakObservability.create(ObservabilityConfig.fromEnv(Map.of(), "svc"), exporter)) {
      Span span = obs.tracer().spanBuilder("GET /voters/" + CEDULA).startSpan();
      body.accept(span);
      span.end();
      obs.flush();
      return exporter.getFinishedSpanItems().get(0);
    }
  }

  @Test
  void attributesNameAndEventsAreSanitizedBeforeExport() {
    SpanData data =
        export(
            span -> {
              span.setAttribute("http.header", "Bearer " + JWT);
              span.setAttribute("http.url", PRESIGNED);
              span.setAttribute("user.cedula", CEDULA);
              span.setAttribute("ballot", "candidate-7");
              span.setAttribute("geo", "-0.180653, -78.467834");
              span.setAttribute("lat", "-0.180653");
              span.setAttribute(AttributeKey.stringArrayKey("tags"), List.of("token=abc", "ok"));
              span.setAttribute("db.rows", 5L);
              span.setAttribute("vote.count", 3L);
              span.addEvent(
                  "login " + JWT,
                  io.opentelemetry.api.common.Attributes.of(
                      AttributeKey.stringKey("detail"), "password=hunter2"));
              span.recordException(new IllegalStateException("cedula " + CEDULA + " rejected"));
            });
    String all = data.toString() + data.getAttributes() + data.getEvents() + data.getName();
    assertThat(all)
        .doesNotContain(JWT)
        .doesNotContain(CEDULA)
        .doesNotContain("Signature=abc123")
        .doesNotContain("candidate-7")
        .doesNotContain("-0.180653")
        .doesNotContain("hunter2")
        .doesNotContain("rejected");
    assertThat(data.getName()).isEqualTo("GET /voters/[REDACTED]");
    assertThat(data.getAttributes().get(AttributeKey.longKey("db.rows"))).isEqualTo(5L);
    assertThat(data.getAttributes().get(AttributeKey.longKey("vote.count"))).isNull();
    assertThat(data.getAttributes().get(AttributeKey.stringArrayKey("tags")))
        .containsExactly("token=[REDACTED]", "ok");
  }

  @Test
  void sensitiveKeysAreRecognisedInAnyLetterCaseIncludingNonAsciiLetters() {
    assertThat(SpanSanitizer.isSensitiveKey("user.C\u00c9DULA")).isTrue();
    assertThat(SpanSanitizer.sanitizeValue("C\u00c9DULA", "x1")).doesNotContain("x1");
    assertThat(SpanSanitizer.isSensitiveKey("Authorization")).isTrue();
    assertThat(SpanSanitizer.isSensitiveKey("db.rows")).isFalse();
  }

  @Test
  void exceptionsAreRecordedByClassNameOnly() {
    SpanData data = export(span -> span.recordException(new IllegalStateException("secret=zz")));
    var event = data.getEvents().get(data.getEvents().size() - 1);
    assertThat(event.getAttributes().get(AttributeKey.stringKey("exception.type")))
        .isEqualTo("java.lang.IllegalStateException");
    assertThat(event.getAttributes().get(AttributeKey.stringKey("exception.message")))
        .isEqualTo("[REDACTED]");
    assertThat(event.getAttributes().get(AttributeKey.stringKey("exception.stacktrace")))
        .isEqualTo("[REDACTED]");
  }

  @Test
  void sanitizerHelpers() {
    assertThat(SpanSanitizer.sanitizeValue("authorization", "anything")).isEqualTo("[REDACTED]");
    assertThat(SpanSanitizer.sanitizeValue("http.method", "GET")).isEqualTo("GET");
    assertThat(SpanSanitizer.sanitizeValue("k", null)).isNull();
    assertThat(SpanSanitizer.isSensitiveKey("Lng")).isTrue();
    assertThat(SpanSanitizer.isSensitiveKey("http.status_code")).isFalse();
    assertThat(SpanSanitizer.errorType(new RuntimeException("x")))
        .isEqualTo("java.lang.RuntimeException");
    assertThat(SpanSanitizer.errorType(null)).isNull();
  }
}
