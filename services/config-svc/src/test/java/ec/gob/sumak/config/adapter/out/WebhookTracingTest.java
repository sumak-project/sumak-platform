package ec.gob.sumak.config.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import ec.gob.sumak.config.adapter.TestTelemetry;
import ec.gob.sumak.config.application.port.ConfigRuleNotification;
import io.opentelemetry.api.trace.SpanKind;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class WebhookTracingTest {
  private static final String PATH = "/hook/synthetic-path-token";
  private static final String CREDENTIAL = "credential" + "-synthetic-value-0001";
  private static final String HMAC_KEY = "hmac" + "-synthetic-value-0002";
  private static final ConfigRuleNotification NOTIFICATION =
      new ConfigRuleNotification(
          UUID.randomUUID(),
          UUID.randomUUID(),
          "SPRINT1_TEST_CHAT",
          "AGE_THRESHOLDS",
          2,
          Instant.parse("2026-06-01T05:00:00Z"),
          Instant.parse("2026-05-01T08:00:00Z"));

  @Test
  void clientSpanIsExportedPropagatedAndFreeOfSecrets() throws IOException {
    var traceparent = new AtomicReference<String>();
    var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        PATH,
        exchange -> {
          traceparent.set(exchange.getRequestHeaders().getFirst("traceparent"));
          exchange.sendResponseHeaders(401, -1);
          exchange.close();
        });
    server.start();
    var url = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + PATH);
    try (var fixture = new TestTelemetry();
        var gateway =
            new SignedWebhookGateway(
                url, CREDENTIAL, HMAC_KEY, Duration.ofSeconds(5), fixture.telemetry)) {
      gateway.send(NOTIFICATION, Instant.parse("2026-05-01T08:00:01Z"));

      var span = fixture.exporter.getFinishedSpanItems().getFirst();
      assertThat(span.getName()).isEqualTo("notify_webhook_send");
      assertThat(span.getKind()).isEqualTo(SpanKind.CLIENT);
      assertThat(traceparent.get()).contains(span.getTraceId()).contains(span.getSpanId());
      assertThat(span.getAttributes().toString())
          .doesNotContain(PATH)
          .doesNotContain(CREDENTIAL)
          .doesNotContain(HMAC_KEY)
          .doesNotContain("SPRINT1_TEST_CHAT")
          .doesNotContain("synthetic-path-token");
    } finally {
      server.stop(0);
    }
  }
}
