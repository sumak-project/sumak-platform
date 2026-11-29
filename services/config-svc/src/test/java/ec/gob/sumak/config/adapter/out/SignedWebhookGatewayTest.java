package ec.gob.sumak.config.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import ec.gob.sumak.config.application.port.ConfigRuleNotification;
import ec.gob.sumak.config.application.port.NotificationGateway.Outcome;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Contract and classification tests against a loopback stub. Synthetic secrets only. */
@Timeout(30)
class SignedWebhookGatewayTest {

  private static final String CREDENTIAL = "synthetic-credential";
  private static final String HMAC_KEY = "synthetic-hmac-key";
  private static final Instant SENT_AT = Instant.parse("2026-05-01T08:00:01.987654Z");
  private static final UUID EVENT = UUID.fromString("11111111-1111-1111-1111-111111111111");
  private static final ConfigRuleNotification NOTIFICATION =
      new ConfigRuleNotification(
          EVENT,
          PostgresNotificationDeliveryStore.deliveryId(EVENT),
          "SPRINT1_TEST_CHAT",
          "AGE_THRESHOLDS",
          2,
          Instant.parse("2026-06-01T05:00:00Z"),
          Instant.parse("2026-05-01T08:00:00Z"));

  private final List<Request> requests = new ArrayList<>();
  private HttpServer server;
  private volatile int status = 200;
  private volatile String response = "";
  private volatile long delayMillis;

  private record Request(byte[] body, String credential, String signature, String contentType) {}

  @BeforeEach
  void start() throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/hooks/v1/notify-telegram",
        exchange -> {
          requests.add(
              new Request(
                  exchange.getRequestBody().readAllBytes(),
                  exchange.getRequestHeaders().getFirst("X-Sumak-Credential"),
                  exchange.getRequestHeaders().getFirst("X-Sumak-Signature"),
                  exchange.getRequestHeaders().getFirst("Content-Type")));
          try {
            Thread.sleep(delayMillis);
          } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
          }
          var bytes = response.getBytes(StandardCharsets.UTF_8);
          exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
          exchange.getResponseBody().write(bytes);
          exchange.close();
        });
    server.start();
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  @Test
  void deliveryIdIsTheNameBasedUuidOfTheDesign() {
    assertThat(NOTIFICATION.deliveryId())
        .isEqualTo(
            UUID.nameUUIDFromBytes(
                (EVENT + "|SPRINT1_TEST_CHAT|TELEGRAM").getBytes(StandardCharsets.UTF_8)));
  }

  @Test
  void sendsOnlyTheContractFieldsSignedOverTheExactBytes() throws GeneralSecurityException {
    response = result("SENT");

    try (var gateway = gateway(Duration.ofSeconds(5))) {
      assertThat(gateway.send(NOTIFICATION, SENT_AT).outcome()).isEqualTo(Outcome.SENT);
    }

    var request = requests.getFirst();
    assertThat(request.credential()).isEqualTo(CREDENTIAL);
    assertThat(request.contentType()).isEqualTo("application/json");
    var mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(HMAC_KEY.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
    assertThat(request.signature())
        .isEqualTo("v1=" + HexFormat.of().formatHex(mac.doFinal(request.body())));
    assertThat(request.body().length).isLessThanOrEqualTo(4096);
    var body = parse(request.body());
    assertThat(body)
        .containsOnlyKeys(
            "deliveryId", "destinationRef", "templateCode", "variables", "sentAt", "nonce")
        .containsEntry("deliveryId", NOTIFICATION.deliveryId().toString())
        .containsEntry("destinationRef", "SPRINT1_TEST_CHAT")
        .containsEntry("templateCode", "CONFIG_RULE_PUBLISHED")
        .containsEntry("sentAt", "2026-05-01T08:00:01Z")
        .containsEntry(
            "variables",
            Map.of(
                "ruleCode",
                "AGE_THRESHOLDS",
                "ruleVersion",
                2,
                "effectiveFrom",
                "2026-06-01T05:00:00Z"));
    assertThat((String) body.get("nonce")).matches("[0-9a-f]{32}");
  }

  @Test
  void aResendKeepsTheDeliveryIdAndRenewsTimeNonceAndSignature() {
    response = result("SENT");

    try (var gateway = gateway(Duration.ofSeconds(5))) {
      gateway.send(NOTIFICATION, SENT_AT);
      gateway.send(NOTIFICATION, SENT_AT.plusSeconds(2));
    }

    var first = parse(requests.get(0).body());
    var second = parse(requests.get(1).body());
    assertThat(second.get("deliveryId")).isEqualTo(first.get("deliveryId"));
    assertThat(second.get("sentAt")).isNotEqualTo(first.get("sentAt"));
    assertThat(second.get("nonce")).isNotEqualTo(first.get("nonce"));
    assertThat(requests.get(1).signature()).isNotEqualTo(requests.get(0).signature());
  }

  @ParameterizedTest
  @CsvSource({
    "200,SENT,SENT",
    "200,FAILED,FAILED",
    "200,UNKNOWN,UNKNOWN",
    "200,IN_PROGRESS,UNKNOWN",
    "200,,UNKNOWN",
    "202,IN_PROGRESS,RETRY_UNCERTAIN",
    "429,,RETRY_NOT_SENT",
    "503,RETRY,RETRY_NOT_SENT",
    "503,,RETRY_UNCERTAIN",
    "502,,RETRY_UNCERTAIN",
    "504,,RETRY_UNCERTAIN",
    "400,,FAILED",
    "401,,FAILED",
    "403,,FAILED",
    "404,,FAILED",
    "409,,FAILED",
    "413,,FAILED",
    "422,,FAILED",
    "500,,UNKNOWN",
    "302,,UNKNOWN"
  })
  void classifiesResponses(int code, String outcome, Outcome expected) {
    status = code;
    response = outcome == null ? "<html>proxy</html>" : result(outcome);

    try (var gateway = gateway(Duration.ofSeconds(5))) {
      assertThat(gateway.send(NOTIFICATION, SENT_AT).outcome()).isEqualTo(expected);
    }
  }

  @Test
  void aResultForAnotherDeliveryIsNotAConfirmation() {
    response =
        "{\"deliveryId\":\"" + UUID.randomUUID() + "\",\"outcome\":\"SENT\",\"duplicate\":false}";

    try (var gateway = gateway(Duration.ofSeconds(5))) {
      assertThat(gateway.send(NOTIFICATION, SENT_AT).outcome()).isEqualTo(Outcome.UNKNOWN);
    }
  }

  @Test
  void aSlowReceiverTimesOutAsUncertain() {
    delayMillis = 2_000;

    try (var gateway = gateway(Duration.ofMillis(200))) {
      assertThat(gateway.send(NOTIFICATION, SENT_AT).outcome()).isEqualTo(Outcome.RETRY_UNCERTAIN);
    }
  }

  @Test
  void anUnreachableReceiverIsUncertainAndTheReasonHidesTheUrl() {
    var url = url();
    server.stop(0);

    try (var gateway =
        new SignedWebhookGateway(url, CREDENTIAL, HMAC_KEY, Duration.ofSeconds(2))) {
      var attempt = gateway.send(NOTIFICATION, SENT_AT);

      assertThat(attempt.outcome()).isEqualTo(Outcome.RETRY_UNCERTAIN);
      assertThat(attempt.reason()).matches("[A-Z_]+");
    }
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"http://n8n.invalid/secret-path", "n8n.invalid/secret-path", "https:secret-path"})
  void onlyHttpsUrlsAreAccepted(String url) {
    assertThatThrownBy(() -> SignedWebhookGateway.secure(url, CREDENTIAL, HMAC_KEY))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageNotContaining("secret-path");
  }

  @Test
  void missingOrReusedSecretsAreRejectedWithoutEchoingThem() {
    var url = "https://n8n.invalid/hooks/v1/notify-telegram";

    assertThatThrownBy(() -> SignedWebhookGateway.secure("", CREDENTIAL, HMAC_KEY))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> SignedWebhookGateway.secure(url, " ", HMAC_KEY))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> SignedWebhookGateway.secure(url, CREDENTIAL, ""))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> SignedWebhookGateway.secure(url, CREDENTIAL, CREDENTIAL))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageNotContaining(CREDENTIAL);
    assertThatThrownBy(
            () -> SignedWebhookGateway.secure("https://bad host/x", CREDENTIAL, HMAC_KEY))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageNotContaining("bad host")
        .hasNoCause();
    SignedWebhookGateway.secure(url, CREDENTIAL, HMAC_KEY).close();
  }

  private SignedWebhookGateway gateway(Duration timeout) {
    return new SignedWebhookGateway(url(), CREDENTIAL, HMAC_KEY, timeout);
  }

  private URI url() {
    return URI.create(
        "http://127.0.0.1:" + server.getAddress().getPort() + "/hooks/v1/notify-telegram");
  }

  private static String result(String outcome) {
    return "{\"deliveryId\":\""
        + NOTIFICATION.deliveryId()
        + "\",\"outcome\":\""
        + outcome
        + "\",\"duplicate\":false}";
  }

  private static Map<String, Object> parse(byte[] body) {
    return JsonMapper.builder().build().readValue(body, new TypeReference<>() {});
  }
}
