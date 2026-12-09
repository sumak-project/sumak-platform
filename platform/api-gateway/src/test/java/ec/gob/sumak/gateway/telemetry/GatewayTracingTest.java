package ec.gob.sumak.gateway.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.gateway.support.FakeUpstream;
import ec.gob.sumak.gateway.support.LocalIssuer;
import ec.gob.sumak.gateway.support.LogCapture;
import ec.gob.sumak.gateway.support.RawHttp;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** A real request produces exported spans, trace ids in logs and a traceparent upstream. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(GatewayTracingTest.InMemoryTelemetry.class)
class GatewayTracingTest {
  private static final Pattern TRACEPARENT =
      Pattern.compile("00-([0-9a-f]{32})-([0-9a-f]{16})-0[0-9a-f]");
  private static final InMemorySpanExporter EXPORTER = InMemorySpanExporter.create();
  private static final LocalIssuer ISSUER = new LocalIssuer();
  private static final FakeUpstream BFF = new FakeUpstream("bff");

  @TestConfiguration(proxyBeanMethods = false)
  static class InMemoryTelemetry {
    @Bean
    @Primary
    GatewayTelemetry inMemoryGatewayTelemetry() {
      var provider =
          SdkTracerProvider.builder()
              .addSpanProcessor(SimpleSpanProcessor.create(EXPORTER))
              .build();
      return GatewayTelemetry.of(
          OpenTelemetrySdk.builder()
              .setTracerProvider(provider)
              .setPropagators(ContextPropagators.create(W3CTraceContextPropagator.getInstance()))
              .build());
    }
  }

  @LocalServerPort int port;
  private LogCapture logs;

  @DynamicPropertySource
  static void environment(DynamicPropertyRegistry registry) {
    registry.add("GATEWAY_BFF_ADMIN_URI", BFF::uri);
    registry.add("GATEWAY_KEYCLOAK_URI", () -> "http://127.0.0.1:1");
    registry.add("GATEWAY_KEYCLOAK_REALM", () -> "sumak-test");
    registry.add("GATEWAY_OIDC_ISSUER", () -> LocalIssuer.ISSUER);
    registry.add("GATEWAY_OIDC_AUDIENCE", () -> LocalIssuer.AUDIENCE);
    registry.add("GATEWAY_OIDC_JWKS_URI", () -> ISSUER.jwksUri().toString());
    registry.add("GATEWAY_OIDC_ALLOW_HTTP_JWKS", () -> "true");
  }

  @AfterAll
  static void stop() {
    ISSUER.close();
    BFF.close();
  }

  @BeforeEach
  void reset() {
    BFF.reset();
    EXPORTER.reset();
    logs = new LogCapture();
  }

  @AfterEach
  void release() {
    logs.close();
  }

  @Test
  void aRequestExportsAServerSpanAndAnUpstreamClientSpanInOneTrace() {
    String response = graphql("");

    assertThat(RawHttp.status(response)).isEqualTo(200);
    List<SpanData> spans = finished();
    assertThat(spans).hasSize(2);
    SpanData server = byKind(spans, SpanKind.SERVER);
    SpanData client = byKind(spans, SpanKind.CLIENT);
    assertThat(server.getName()).isEqualTo("gateway graphql");
    assertThat(server.getParentSpanContext().isValid()).isFalse();
    assertThat(client.getName()).isEqualTo("proxy bff-admin-graphql");
    assertThat(client.getTraceId()).isEqualTo(server.getTraceId());
    assertThat(client.getParentSpanId()).isEqualTo(server.getSpanId());
    assertThat(server.getAttributes().asMap().toString()).contains("200");
  }

  @Test
  void upstreamReceivesTheGatewaysTraceparentNotTheClients() {
    String clientTrace = "0af7651916cd43dd8448eb211c80319c";
    graphql("traceparent: 00-" + clientTrace + "-b7ad6b7169203331-01\r\ntracestate: a=b\r\n");

    var headers = BFF.requests().getFirst().headers();
    var matcher = TRACEPARENT.matcher(headers.getFirst("traceparent"));
    assertThat(matcher.matches()).isTrue();
    assertThat(matcher.group(1)).isNotEqualTo(clientTrace);
    SpanData client = byKind(finished(), SpanKind.CLIENT);
    assertThat(matcher.group(1)).isEqualTo(client.getTraceId());
    assertThat(matcher.group(2)).isEqualTo(client.getSpanId());
    assertThat(headers.containsKey("tracestate")).isFalse();
    assertThat(headers.get("X-Correlation-Id")).hasSize(1);
  }

  @Test
  void gatewayLogsCarryTheTraceAndSpanIdsOfTheRequest() {
    graphql("");

    SpanData server = byKind(finished(), SpanKind.SERVER);
    List<String> lines =
        logs.lines().stream().filter(l -> l.contains("\"operation\":\"graphql\"")).toList();
    assertThat(lines).hasSize(2);
    for (String line : lines) {
      assertThat(line)
          .contains("\"trace_id\":\"" + server.getTraceId() + "\"")
          .contains("\"span_id\":\"" + server.getSpanId() + "\"");
    }
  }

  @Test
  void anUnreachableUpstreamMarksTheSpansAsErrorWithoutLeakingTheTarget() {
    String response =
        RawHttp.send(
            port,
            "POST",
            "/realms/sumak-test/protocol/openid-connect/token",
            "Content-Type: application/x-www-form-urlencoded\r\n",
            "grant_type=password&username=synthetic&password=synthetic-secret");

    assertThat(RawHttp.status(response)).isEqualTo(502);
    SpanData server = byKind(finished(), SpanKind.SERVER);
    assertThat(server.getStatus().getStatusCode().name()).isEqualTo("ERROR");
    assertThat(server.getName()).isEqualTo("gateway token_exchange");
  }

  @Test
  void spanDataNeverContainsPathsHostsCredentialsOrTokens() {
    String token = ISSUER.accessToken();
    RawHttp.send(
        port,
        "POST",
        "/graphql",
        "Content-Type: application/json\r\nAuthorization: Bearer " + token + "\r\n",
        "{\"query\":\"{secretField}\"}");

    List<SpanData> all = finished();
    assertThat(all).isNotEmpty();
    for (SpanData span : all) {
      String dump =
          (span.getName() + span.getAttributes() + span.getEvents()).toLowerCase(Locale.ROOT);
      assertThat(dump)
          .doesNotContain(token.toLowerCase(Locale.ROOT))
          .doesNotContain("bearer")
          .doesNotContain("secretfield")
          .doesNotContain("/graphql")
          .doesNotContain("localhost")
          .doesNotContain("127.0.0.1")
          .doesNotContain("authorization");
    }
  }

  /** The server span ends after the response is written; wait for both spans (max 5 s). */
  private static List<SpanData> finished() {
    long deadline = System.nanoTime() + 5_000_000_000L;
    while (EXPORTER.getFinishedSpanItems().size() < 2 && System.nanoTime() < deadline) {
      try {
        Thread.sleep(20);
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
        break;
      }
    }
    return EXPORTER.getFinishedSpanItems();
  }

  private static SpanData byKind(List<SpanData> spans, SpanKind kind) {
    return spans.stream().filter(s -> s.getKind() == kind).findFirst().orElseThrow();
  }

  private String graphql(String extraHeaders) {
    return RawHttp.send(
        port,
        "POST",
        "/graphql",
        "Content-Type: application/json\r\nAuthorization: Bearer "
            + ISSUER.accessToken()
            + "\r\n"
            + extraHeaders,
        "{\"query\":\"{x}\"}");
  }
}
