package ec.gob.sumak.notification.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import ec.gob.sumak.notification.adapter.NotificationTelemetry;
import ec.gob.sumak.notification.application.port.TelegramDispatcher.Message;
import ec.gob.sumak.notification.application.port.TelegramDispatcher.Outcome;
import ec.gob.sumak.notification.logging.LogCapture;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class SignedTelegramWebhookGatewayTest {
  private static final String CREDENTIAL = "synthetic-credential";
  private static final String KEY = "synthetic-hmac-key";
  private static final String CHAT = "123456789";
  private final UUID delivery = UUID.randomUUID();
  private final AtomicReference<byte[]> body = new AtomicReference<>();
  private final AtomicReference<String> signature = new AtomicReference<>();
  private final AtomicReference<String> credential = new AtomicReference<>();
  private final AtomicInteger status = new AtomicInteger(200);
  private final AtomicReference<String> answer = new AtomicReference<>();
  private HttpServer server;

  @BeforeEach
  void start() throws IOException {
    answer.set("{\"deliveryId\":\"" + delivery + "\",\"outcome\":\"SENT\"}");
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/hook",
        exchange -> {
          body.set(exchange.getRequestBody().readAllBytes());
          signature.set(exchange.getRequestHeaders().getFirst("X-Sumak-Signature"));
          credential.set(exchange.getRequestHeaders().getFirst("X-Sumak-Credential"));
          byte[] bytes = answer.get().getBytes(StandardCharsets.UTF_8);
          exchange.sendResponseHeaders(status.get(), bytes.length);
          exchange.getResponseBody().write(bytes);
          exchange.close();
        });
    server.start();
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  private SignedTelegramWebhookGateway gateway() {
    return new SignedTelegramWebhookGateway(
        URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/hook"),
        CREDENTIAL,
        KEY,
        Duration.ofSeconds(3),
        NotificationTelemetry.noop(),
        Clock.fixed(Instant.parse("2026-12-07T10:00:00.789Z"), ZoneOffset.UTC),
        null);
  }

  private Message message() {
    return new Message(
        delivery,
        CHAT,
        "CONFIG_RULE_PUBLISHED",
        Map.of(
            "rule_code", "VOTING_WINDOW",
            "rule_version", "2",
            "effective_from", "2026-12-08T00:00:00Z",
            "unlisted", "dropped"));
  }

  @Test
  void sendsTheSignedV12Body() throws Exception {
    var attempt = gateway().send(message());
    assertThat(attempt.outcome()).isEqualTo(Outcome.SENT);
    assertThat(credential.get()).isEqualTo(CREDENTIAL);
    var mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(KEY.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
    assertThat(signature.get())
        .isEqualTo("v1=" + HexFormat.of().formatHex(mac.doFinal(body.get())));
    var json = JsonMapper.builder().build().readTree(body.get());
    assertThat(json.propertyNames())
        .containsExactlyInAnyOrder(
            "deliveryId",
            "destinationRef",
            "chatId",
            "templateCode",
            "variables",
            "sentAt",
            "nonce");
    assertThat(json.get("deliveryId").asString()).isEqualTo(delivery.toString());
    assertThat(json.get("destinationRef").asString()).isEqualTo("RECIPIENT_CHAT");
    assertThat(json.get("chatId").asString()).isEqualTo(CHAT);
    assertThat(json.get("templateCode").asString()).isEqualTo("CONFIG_RULE_PUBLISHED");
    assertThat(json.get("sentAt").asString()).isEqualTo("2026-12-07T10:00:00Z");
    assertThat(json.get("nonce").asString()).matches("[0-9a-f]{32}");
    assertThat(json.get("variables").propertyNames())
        .containsExactlyInAnyOrder("ruleCode", "ruleVersion", "effectiveFrom");
    assertThat(body.get().length).isLessThanOrEqualTo(4096);
  }

  @Test
  void classifiesReceiverAnswers() {
    status.set(400);
    assertThat(gateway().send(message()).outcome()).isEqualTo(Outcome.FAILED);
    status.set(429);
    assertThat(gateway().send(message()).outcome()).isEqualTo(Outcome.RETRY_NOT_SENT);
    status.set(504);
    assertThat(gateway().send(message()).outcome()).isEqualTo(Outcome.RETRY_UNCERTAIN);
    status.set(200);
    answer.set("{\"deliveryId\":\"" + UUID.randomUUID() + "\",\"outcome\":\"SENT\"}");
    assertThat(gateway().send(message()).outcome()).isEqualTo(Outcome.UNKNOWN);
  }

  @Test
  void aDeadEndpointIsUncertainAndNothingSensitiveIsLogged() {
    int port = server.getAddress().getPort();
    server.stop(0);
    try (var logs = new LogCapture()) {
      var attempt = gateway().send(message());
      assertThat(attempt.outcome()).isEqualTo(Outcome.RETRY_UNCERTAIN);
      assertThat(logs.output())
          .doesNotContain(CHAT)
          .doesNotContain(CREDENTIAL)
          .doesNotContain(KEY)
          .doesNotContain(String.valueOf(port));
    }
  }

  @Test
  void secureRequiresHttpsAndDistinctSecrets() {
    var telemetry = NotificationTelemetry.noop();
    assertThatThrownBy(
            () -> SignedTelegramWebhookGateway.secure("http://n8n/hook", "c", "k", null, telemetry))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                SignedTelegramWebhookGateway.secure(
                    "https://n8n/hook", "same", "same", null, telemetry))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> SignedTelegramWebhookGateway.secure("https://n8n/hook", "", "k", null, telemetry))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
