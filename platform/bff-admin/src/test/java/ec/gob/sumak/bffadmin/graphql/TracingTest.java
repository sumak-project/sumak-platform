package ec.gob.sumak.bffadmin.graphql;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.bffadmin.support.JsonLogCapture;
import io.grpc.Status;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;

/** SCRUM-192: spans exported to an in-memory exporter, MDC ids, propagation, no sensitive data. */
@Import(TracingTest.InMemoryTelemetry.class)
class TracingTest extends ComponentTest {
  private static final String TRACE = "0af7651916cd43dd8448eb211c80319c";
  private static final String PARENT_SPAN = "b7ad6b7169203331";
  private static final InMemorySpanExporter SPANS = InMemorySpanExporter.create();

  @TestConfiguration(proxyBeanMethods = false)
  static class InMemoryTelemetry {
    @Bean
    @Primary
    OpenTelemetry inMemoryOpenTelemetry() {
      return OpenTelemetrySdk.builder()
          .setTracerProvider(
              SdkTracerProvider.builder()
                  .addSpanProcessor(SimpleSpanProcessor.create(SPANS))
                  .build())
          .setPropagators(ContextPropagators.create(W3CTraceContextPropagator.getInstance()))
          .build();
    }
  }

  @BeforeEach
  void clearSpans() {
    SPANS.reset();
  }

  private void post(String token, String traceparent) {
    var request = client.http().post().uri("/graphql").contentType(MediaType.APPLICATION_JSON);
    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }
    if (traceparent != null) {
      request.header("traceparent", traceparent);
    }
    request.bodyValue(Map.of("query", Operations.ME)).exchange().expectStatus().isOk();
  }

  /** The server span ends after the response is written, so wait for it instead of racing it. */
  private static void awaitSpans(int expected) {
    var deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
    while (SPANS.getFinishedSpanItems().size() < expected && System.nanoTime() < deadline) {
      try {
        Thread.sleep(10);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return;
      }
    }
  }

  private SpanData span(SpanKind kind) {
    return SPANS.getFinishedSpanItems().stream()
        .filter(span -> span.getKind() == kind)
        .findFirst()
        .orElseThrow();
  }

  @Test
  void inboundGraphQlAndOutboundGrpcAreOneTraceWithTheCallerAsParent() {
    IDENTITY.respond(Operations.me(1));

    post(ISSUER.accessToken(), "00-" + TRACE + "-" + PARENT_SPAN + "-01");
    awaitSpans(2);

    var server = span(SpanKind.SERVER);
    var clientSpan = span(SpanKind.CLIENT);
    assertThat(SPANS.getFinishedSpanItems()).hasSize(2);
    assertThat(server.getTraceId()).isEqualTo(TRACE);
    assertThat(server.getParentSpanId()).isEqualTo(PARENT_SPAN);
    assertThat(server.getName()).isEqualTo("graphql anonymous");
    assertThat(clientSpan.getTraceId()).isEqualTo(TRACE);
    assertThat(clientSpan.getParentSpanId()).isEqualTo(server.getSpanId());
    assertThat(clientSpan.getName()).isEqualTo("grpc identity/MY_ADMIN_IDENTITY");
    assertThat(clientSpan.getStatus().getStatusCode()).isNotEqualTo(StatusCode.ERROR);
    // The backend received the client span as traceparent.
    assertThat(IDENTITY.lastTraceparent())
        .isEqualTo("00-" + TRACE + "-" + clientSpan.getSpanId() + "-01");
  }

  @Test
  void withoutACallerTraceparentTheServerSpanIsARootAndInvalidOnesAreIgnored() {
    IDENTITY.respond(Operations.me(1));

    post(ISSUER.accessToken(), "not-a-traceparent");
    awaitSpans(2);

    var server = span(SpanKind.SERVER);
    assertThat(server.getParentSpanContext().isValid()).isFalse();
    assertThat(server.getTraceId()).isNotEqualTo(TRACE);
    assertThat(IDENTITY.lastTraceparent()).contains(server.getTraceId());
  }

  @Test
  void aBackendFailureMarksTheClientSpanAndTheOperationSpanWithCodesOnly() {
    IDENTITY.fail(Status.INTERNAL);

    post(ISSUER.accessToken(), null);
    awaitSpans(2);

    var clientSpan = span(SpanKind.CLIENT);
    assertThat(clientSpan.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
    assertThat(clientSpan.getStatus().getDescription()).isEmpty();
    assertThat(clientSpan.getAttributes().asMap().values()).contains("INTERNAL");
    assertThat(span(SpanKind.SERVER).getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
  }

  @Test
  void aRejectedRequestStillProducesOnlyAServerSpan() {
    post(null, null);
    awaitSpans(1);

    assertThat(SPANS.getFinishedSpanItems()).hasSize(1);
    assertThat(span(SpanKind.SERVER).getAttributes().asMap().values()).contains("UNAUTHENTICATED");
    assertThat(IDENTITY.calls()).isEmpty();
  }

  @Test
  void logsCarryTheTraceAndSpanIdsOfTheRequest() {
    IDENTITY.respond(Operations.me(1));
    try (var capture = new JsonLogCapture()) {
      post(ISSUER.accessToken(), "00-" + TRACE + "-" + PARENT_SPAN + "-01");
      awaitSpans(2);

      var server = span(SpanKind.SERVER);
      var clientSpan = span(SpanKind.CLIENT);
      var output = capture.output();
      assertThat(output.lines().filter(l -> l.contains("graphql operation started")))
          .allSatisfy(
              line ->
                  assertThat(line)
                      .contains("\"trace_id\":\"" + TRACE + "\"")
                      .contains("\"span_id\":\"" + server.getSpanId() + "\""));
      assertThat(output.lines().filter(l -> l.contains("graphql operation completed")))
          .isNotEmpty()
          .allSatisfy(line -> assertThat(line).contains("\"trace_id\":\"" + TRACE + "\""));
      assertThat(output.lines().filter(l -> l.contains("identity call completed")))
          .isNotEmpty()
          .allSatisfy(
              line ->
                  assertThat(line)
                      .contains("\"trace_id\":\"" + TRACE + "\"")
                      .contains("\"span_id\":\"" + clientSpan.getSpanId() + "\""));
    }
  }

  @Test
  void spansNeverCarrySensitiveAttributes() {
    String token = ISSUER.accessToken();
    String payload = token.split("\\.")[1];
    IDENTITY.respond(Operations.me(1));
    post(token, null);
    IDENTITY.fail(Status.INTERNAL);
    post(token, null);

    Set<String> allowedKeys =
        Set.of(
            "graphql.operation.name",
            "rpc.system",
            "rpc.service",
            "rpc.method",
            "error_code",
            "correlation_id");
    assertThat(SPANS.getFinishedSpanItems()).isNotEmpty();
    for (SpanData span : SPANS.getFinishedSpanItems()) {
      span.getAttributes()
          .forEach(
              (key, value) -> {
                assertThat(allowedKeys).contains(key.getKey());
                assertThat(String.valueOf(value))
                    .doesNotContain(token, payload, "secret-backend-detail");
              });
      assertThat(span.getName().toLowerCase(Locale.ROOT)).doesNotContain("bearer", "secret");
      span.getEvents()
          .forEach(
              event ->
                  assertThat(event.getAttributes().asMap().toString())
                      .doesNotContain(token, "secret-backend-detail"));
    }
  }
}
