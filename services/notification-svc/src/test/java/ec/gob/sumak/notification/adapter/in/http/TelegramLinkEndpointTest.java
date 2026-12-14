package ec.gob.sumak.notification.adapter.in.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.notification.adapter.NotificationTelemetry;
import ec.gob.sumak.notification.application.InMemoryEventStore;
import ec.gob.sumak.notification.application.InMemoryLinkTokens;
import ec.gob.sumak.notification.application.InMemoryStores;
import ec.gob.sumak.notification.application.TelegramLinkService;
import ec.gob.sumak.notification.application.port.TelegramDispatcher;
import ec.gob.sumak.notification.logging.LogCapture;
import ec.gob.sumak.resilience.Policy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class TelegramLinkEndpointTest {
  private static final String CREDENTIAL = "synthetic-inbound-credential";
  private static final String KEY = "synthetic-inbound-signing-key";
  private static final String CHAT = "424242424";
  private final InMemoryStores stores = new InMemoryStores();
  private final InMemoryEventStore events = new InMemoryEventStore(stores);
  private final List<TelegramDispatcher.Message> sent = new ArrayList<>();
  private final Policy direct =
      new Policy() {
        @Override
        public <T> T execute(Supplier<T> operation) {
          return operation.get();
        }
      };
  private final TelegramLinkService links =
      new TelegramLinkService(
          stores,
          new InMemoryLinkTokens(),
          events,
          message -> {
            sent.add(message);
            return new TelegramDispatcher.Attempt(TelegramDispatcher.Outcome.SENT, null);
          },
          Runnable::run,
          direct,
          Clock.systemUTC(),
          "SumakLocalBot");
  private final TelegramLinkEndpoint endpoint =
      new TelegramLinkEndpoint(links, NotificationTelemetry.noop(), CREDENTIAL, KEY);
  private TelegramLinkHttpServer server;

  @AfterEach
  void stop() {
    if (server != null) {
      server.stop();
    }
  }

  private static String sign(String body, String key) throws Exception {
    var mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
    return "v1=" + HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
  }

  private static Map<String, String> headers(String body, String credential, String key)
      throws Exception {
    return Map.of("x-sumak-credential", credential, "x-sumak-signature", sign(body, key));
  }

  private String freshToken() {
    var link = links.create(UUID.randomUUID(), "Ana", null, UUID.randomUUID());
    return link.deepLink().substring(link.deepLink().indexOf("start=") + 6);
  }

  private TelegramLinkEndpoint.Reply post(String body, Map<String, String> headers) {
    return endpoint.handle(
        "POST", TelegramLinkEndpoint.PATH, headers, body.getBytes(StandardCharsets.UTF_8));
  }

  @Test
  void aValidSignedRequestLinksTheChatAndRepeatsAreIdempotent() throws Exception {
    var body = "{\"token\":\"" + freshToken() + "\",\"chatId\":\"" + CHAT + "\"}";
    assertThat(post(body, headers(body, CREDENTIAL, KEY)).status()).isEqualTo(200);
    assertThat(post(body, headers(body, CREDENTIAL, KEY)).status()).isEqualTo(200);
    assertThat(events.chats.values()).containsExactly(CHAT);
    assertThat(sent).hasSize(2);
  }

  @Test
  void aNumericChatIdIsAccepted() throws Exception {
    var body = "{\"token\":\"" + freshToken() + "\",\"chatId\":" + CHAT + ",\"firstName\":\"Ana\"}";
    assertThat(post(body, headers(body, CREDENTIAL, KEY)).status()).isEqualTo(200);
  }

  @Test
  void aBadSignatureOrCredentialIsRejectedAndNothingIsLinked() throws Exception {
    var body = "{\"token\":\"" + freshToken() + "\",\"chatId\":\"" + CHAT + "\"}";
    assertThat(post(body, headers(body, CREDENTIAL, "other-key")).status()).isEqualTo(401);
    assertThat(post(body, headers(body, "other-credential", KEY)).status()).isEqualTo(401);
    assertThat(post(body, Map.of()).status()).isEqualTo(401);
    assertThat(post(body + " ", headers(body, CREDENTIAL, KEY)).status()).isEqualTo(401);
    assertThat(events.chats).isEmpty();
  }

  @Test
  void anOversizedBodyIsRejectedBeforeAnyCheck() throws Exception {
    var body = "{\"token\":\"" + "A".repeat(5000) + "\",\"chatId\":\"" + CHAT + "\"}";
    var reply = post(body, headers(body, CREDENTIAL, KEY));
    assertThat(reply.status()).isEqualTo(413);
  }

  @Test
  void unknownUsedOrExpiredLinksAnswerTheSameGeneric404() throws Exception {
    var unknown = "{\"token\":\"" + "A".repeat(43) + "\",\"chatId\":\"" + CHAT + "\"}";
    var first = post(unknown, headers(unknown, CREDENTIAL, KEY));
    var token = freshToken();
    var ok = "{\"token\":\"" + token + "\",\"chatId\":\"" + CHAT + "\"}";
    post(ok, headers(ok, CREDENTIAL, KEY));
    var other = "{\"token\":\"" + token + "\",\"chatId\":\"111111111\"}";
    var second = post(other, headers(other, CREDENTIAL, KEY));
    assertThat(first.status()).isEqualTo(404);
    assertThat(second).isEqualTo(first);
    assertThat(first.body()).isEqualTo("{\"error\":\"LINK_INVALID\"}");
  }

  @Test
  void malformedBodiesAndWrongMethodOrPathAreRejected() throws Exception {
    var notJson = "not json";
    assertThat(post(notJson, headers(notJson, CREDENTIAL, KEY)).status()).isEqualTo(400);
    var missing = "{\"chatId\":\"" + CHAT + "\"}";
    assertThat(post(missing, headers(missing, CREDENTIAL, KEY)).status()).isEqualTo(400);
    assertThat(endpoint.handle("GET", TelegramLinkEndpoint.PATH, Map.of(), new byte[0]).status())
        .isEqualTo(405);
    assertThat(endpoint.handle("POST", "/other", Map.of(), new byte[0]).status()).isEqualTo(404);
  }

  @Test
  void failsClosedWithoutDistinctSecrets() {
    assertThatThrownBy(() -> new TelegramLinkEndpoint(links, NotificationTelemetry.noop(), "", KEY))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> new TelegramLinkEndpoint(links, NotificationTelemetry.noop(), KEY, KEY))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void neitherTokenChatNorSecretsAreLogged() throws Exception {
    try (var logs = new LogCapture()) {
      var token = freshToken();
      var body = "{\"token\":\"" + token + "\",\"chatId\":\"" + CHAT + "\"}";
      post(body, headers(body, CREDENTIAL, KEY));
      post(body, headers(body, CREDENTIAL, "other-key"));
      assertThat(logs.output())
          .doesNotContain(token)
          .doesNotContain(CHAT)
          .doesNotContain(KEY)
          .doesNotContain(CREDENTIAL);
    }
  }

  @Test
  void theRealListenerEnforcesTheBodyLimitAndServesTheEndpoint() throws Exception {
    server = new TelegramLinkHttpServer(endpoint, 0);
    server.start();
    var client = HttpClient.newHttpClient();
    var uri = URI.create("http://127.0.0.1:" + server.port() + TelegramLinkEndpoint.PATH);
    var body = "{\"token\":\"" + freshToken() + "\",\"chatId\":\"" + CHAT + "\"}";
    var ok =
        client.send(
            HttpRequest.newBuilder(uri)
                .header("X-Sumak-Credential", CREDENTIAL)
                .header("X-Sumak-Signature", sign(body, KEY))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build(),
            HttpResponse.BodyHandlers.ofString());
    assertThat(ok.statusCode()).isEqualTo(200);
    assertThat(ok.headers().firstValue("Cache-Control")).contains("no-store");
    var big = "x".repeat(10_000);
    var oversized =
        client.send(
            HttpRequest.newBuilder(uri).POST(HttpRequest.BodyPublishers.ofString(big)).build(),
            HttpResponse.BodyHandlers.ofString());
    assertThat(oversized.statusCode()).isEqualTo(413);
  }
}
