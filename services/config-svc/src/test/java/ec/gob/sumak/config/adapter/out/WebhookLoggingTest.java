package ec.gob.sumak.config.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import ec.gob.sumak.config.application.port.ConfigRuleNotification;
import ec.gob.sumak.config.logging.LogCapture;
import ec.gob.sumak.logging.CorrelationId;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** The webhook sender logs outcomes and codes only, never the URL, secrets or payload. */
class WebhookLoggingTest {
  private static final String TOKEN_PATH = "/hooks/v1/notify-telegram-token-synthetic-0001";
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
  void rejectedAttemptLogsErrorCodeAndPropagatesCorrelationIdWithoutSecrets() throws IOException {
    var forwarded = new AtomicReference<String>();
    var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        TOKEN_PATH,
        exchange -> {
          forwarded.set(exchange.getRequestHeaders().getFirst(CorrelationId.HEADER));
          exchange.sendResponseHeaders(401, -1);
          exchange.close();
        });
    server.start();
    var url = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + TOKEN_PATH);
    try (var capture = new LogCapture();
        var scope = CorrelationId.open("corr-webhook-0001");
        var gateway = new SignedWebhookGateway(url, CREDENTIAL, HMAC_KEY, Duration.ofSeconds(5))) {
      gateway.send(NOTIFICATION, Instant.parse("2026-05-01T08:00:01Z"));

      assertThat(forwarded.get()).isEqualTo("corr-webhook-0001");
      assertThat(capture.output())
          .contains("\"operation\":\"webhook_send\"")
          .contains("\"correlation_id\":\"corr-webhook-0001\"")
          .doesNotContain(TOKEN_PATH)
          .doesNotContain(CREDENTIAL)
          .doesNotContain(HMAC_KEY)
          .doesNotContain("SPRINT1_TEST_CHAT");
    } finally {
      server.stop(0);
    }
  }

  @Test
  void networkFailureWarnsWithErrorCode() {
    var url = URI.create("http://127.0.0.1:1" + TOKEN_PATH);
    try (var capture = new LogCapture();
        var gateway = new SignedWebhookGateway(url, CREDENTIAL, HMAC_KEY, Duration.ofSeconds(2))) {
      gateway.send(NOTIFICATION, Instant.parse("2026-05-01T08:00:01Z"));

      assertThat(capture.output())
          .contains("\"level\":\"WARN\"")
          .contains("\"error_code\":\"NETWORK_ERROR\"")
          .doesNotContain(TOKEN_PATH)
          .doesNotContain(CREDENTIAL);
    }
  }
}
