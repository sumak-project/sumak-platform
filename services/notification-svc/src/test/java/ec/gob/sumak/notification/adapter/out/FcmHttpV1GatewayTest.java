package ec.gob.sumak.notification.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import ec.gob.sumak.notification.adapter.NotificationTelemetry;
import ec.gob.sumak.notification.application.port.FcmDispatcher.Message;
import ec.gob.sumak.notification.application.port.FcmDispatcher.Outcome;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

class FcmHttpV1GatewayTest {
  // Built from parts so secret scanners never see a literal key block.
  private static final String PEM_BEGIN = "-----BEGIN " + "PRIVATE" + " KEY-----";
  private static final String PEM_END = "-----END " + "PRIVATE" + " KEY-----";
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String EMAIL = "push@synthetic-project.iam.example";
  private static final String PROJECT = "synthetic-project";
  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2026-12-07T10:00:00Z"), ZoneOffset.UTC);

  private KeyPair keys;
  private HttpServer server;
  private String base;
  private final AtomicInteger tokenHits = new AtomicInteger();
  private final List<String> tokenBodies = new CopyOnWriteArrayList<>();
  private final List<String> sendAuth = new CopyOnWriteArrayList<>();
  private final List<String> sendBodies = new CopyOnWriteArrayList<>();
  private volatile int tokenStatus = 200;
  private volatile int sendStatus = 200;
  private volatile String sendResponse = "{}";
  private volatile long sendDelayMillis;
  private FcmHttpV1Gateway gateway;

  @BeforeEach
  void start() throws Exception {
    var generator = KeyPairGenerator.getInstance("RSA");
    generator.initialize(2048);
    keys = generator.generateKeyPair();
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.setExecutor(Executors.newCachedThreadPool());
    server.createContext(
        "/token",
        exchange -> {
          int hit = tokenHits.incrementAndGet();
          tokenBodies.add(new String(exchange.getRequestBody().readAllBytes(), UTF8));
          reply(exchange, tokenStatus, "{\"access_token\":\"at-" + hit + "\",\"expires_in\":3600}");
        });
    server.createContext(
        "/v1/projects/" + PROJECT + "/messages:send",
        exchange -> {
          sendAuth.add(exchange.getRequestHeaders().getFirst("Authorization"));
          sendBodies.add(new String(exchange.getRequestBody().readAllBytes(), UTF8));
          if (sendDelayMillis > 0) {
            try {
              Thread.sleep(sendDelayMillis);
            } catch (InterruptedException interrupted) {
              Thread.currentThread().interrupt();
            }
          }
          reply(exchange, sendStatus, sendResponse);
        });
    server.start();
    base = "http://127.0.0.1:" + server.getAddress().getPort();
    gateway = gateway(Duration.ofSeconds(5));
  }

  @AfterEach
  void stop() {
    gateway.close();
    server.stop(0);
    ((java.util.concurrent.ExecutorService) server.getExecutor()).shutdownNow();
  }

  private static final java.nio.charset.Charset UTF8 = StandardCharsets.UTF_8;

  private static void reply(HttpExchange exchange, int status, String body) throws IOException {
    byte[] bytes = body.getBytes(UTF8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length);
    try (var out = exchange.getResponseBody()) {
      out.write(bytes);
    }
  }

  private FcmHttpV1Gateway gateway(Duration timeout) {
    return new FcmHttpV1Gateway(
        PROJECT,
        EMAIL,
        keys.getPrivate(),
        URI.create(base + "/token"),
        base,
        timeout,
        NotificationTelemetry.noop(),
        CLOCK);
  }

  private static Message message() {
    return new Message(UUID.randomUUID(), "synthetic-device-token", "Titulo", "Cuerpo");
  }

  @Test
  void sendsWithBearerAndNotificationBody() throws Exception {
    var attempt = gateway.send(message());
    assertThat(attempt.outcome()).isEqualTo(Outcome.SENT);
    assertThat(sendAuth).containsExactly("Bearer at-1");
    var sent = JSON.readTree(sendBodies.get(0)).path("message");
    assertThat(sent.path("token").asString("")).isEqualTo("synthetic-device-token");
    assertThat(sent.path("notification").path("title").asString("")).isEqualTo("Titulo");
    assertThat(sent.path("notification").path("body").asString("")).isEqualTo("Cuerpo");
  }

  @Test
  void jwtAssertionIsSignedRs256WithTheExpectedClaims() throws Exception {
    gateway.send(message());
    var form = tokenBodies.get(0);
    assertThat(form).contains("grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer");
    String assertion = URLDecoder.decode(form.split("assertion=")[1], UTF8);
    var parts = assertion.split("\\.");
    assertThat(parts).hasSize(3);
    var decoder = Base64.getUrlDecoder();
    var header = JSON.readTree(decoder.decode(parts[0]));
    assertThat(header.path("alg").asString("")).isEqualTo("RS256");
    var claims = JSON.readTree(decoder.decode(parts[1]));
    assertThat(claims.path("iss").asString("")).isEqualTo(EMAIL);
    assertThat(claims.path("scope").asString(""))
        .isEqualTo("https://www.googleapis.com/auth/firebase.messaging");
    assertThat(claims.path("aud").asString("")).isEqualTo(base + "/token");
    assertThat(claims.path("iat").asLong()).isEqualTo(CLOCK.instant().getEpochSecond());
    assertThat(claims.path("exp").asLong()).isEqualTo(CLOCK.instant().getEpochSecond() + 3600);
    var verifier = Signature.getInstance("SHA256withRSA");
    verifier.initVerify(keys.getPublic());
    verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
    assertThat(verifier.verify(decoder.decode(parts[2]))).isTrue();
  }

  @Test
  void accessTokenIsCachedAcrossSends() {
    gateway.send(message());
    gateway.send(message());
    assertThat(tokenHits.get()).isEqualTo(1);
    assertThat(sendAuth).containsExactly("Bearer at-1", "Bearer at-1");
  }

  @Test
  void notFoundMeansInvalidToken() {
    sendStatus = 404;
    assertThat(gateway.send(message()).outcome()).isEqualTo(Outcome.INVALID_TOKEN);
  }

  @Test
  void badRequestWithUnregisteredDetailMeansInvalidToken() {
    sendStatus = 400;
    sendResponse = "{\"error\":{\"details\":[{\"errorCode\":\"UNREGISTERED\"}]}}";
    assertThat(gateway.send(message()).outcome()).isEqualTo(Outcome.INVALID_TOKEN);
  }

  @Test
  void otherBadRequestFails() {
    sendStatus = 400;
    sendResponse = "{\"error\":{\"details\":[{\"errorCode\":\"INVALID_ARGUMENT\"}]}}";
    assertThat(gateway.send(message()).outcome()).isEqualTo(Outcome.FAILED);
    sendResponse = "not json";
    assertThat(gateway.send(message()).outcome()).isEqualTo(Outcome.FAILED);
  }

  @Test
  void throttlingIsRetryableWithoutSending() {
    sendStatus = 429;
    var attempt = gateway.send(message());
    assertThat(attempt.outcome()).isEqualTo(Outcome.RETRY_NOT_SENT);
    assertThat(attempt.reasonCode()).isEqualTo("HTTP_429");
  }

  @Test
  void unauthorizedInvalidatesTheCachedAccessToken() {
    sendStatus = 401;
    assertThat(gateway.send(message()).outcome()).isEqualTo(Outcome.RETRY_NOT_SENT);
    sendStatus = 200;
    assertThat(gateway.send(message()).outcome()).isEqualTo(Outcome.SENT);
    assertThat(tokenHits.get()).isEqualTo(2);
    assertThat(sendAuth).containsExactly("Bearer at-1", "Bearer at-2");
  }

  @Test
  void serverErrorIsUnknownAndNeverResent() {
    sendStatus = 500;
    var attempt = gateway.send(message());
    assertThat(attempt.outcome()).isEqualTo(Outcome.UNKNOWN);
    assertThat(sendBodies).hasSize(1);
  }

  @Test
  void tokenEndpointFailureIsRetryableAndNothingIsSent() {
    tokenStatus = 500;
    var attempt = gateway.send(message());
    assertThat(attempt.outcome()).isEqualTo(Outcome.RETRY_NOT_SENT);
    assertThat(attempt.reasonCode()).isEqualTo("TOKEN_HTTP_500");
    assertThat(sendBodies).isEmpty();
  }

  @Test
  void timeoutIsUnknown() {
    gateway.close();
    gateway = gateway(Duration.ofMillis(1000));
    // Warm the access-token cache first: the cold token fetch (RSA signing, new HTTP client)
    // shares the same short timeout and made this test flaky under load (TOKEN_UNAVAILABLE).
    assertThat(gateway.send(message()).outcome()).isEqualTo(Outcome.SENT);
    sendDelayMillis = 3000;
    var attempt = gateway.send(message());
    assertThat(attempt.outcome()).isEqualTo(Outcome.UNKNOWN);
    assertThat(attempt.reasonCode()).isEqualTo("TIMEOUT");
  }

  @Test
  void credentialFileIsValidatedWithoutEchoingItsContent(@TempDir Path dir) throws Exception {
    var pem =
        PEM_BEGIN
            + "\n"
            + Base64.getMimeEncoder(64, "\n".getBytes(UTF8))
                .encodeToString(keys.getPrivate().getEncoded())
            + "\n"
            + PEM_END
            + "\n";
    var valid = dir.resolve("valid.json");
    Files.writeString(valid, account("service_account", pem));
    try (var ok =
        FcmHttpV1Gateway.fromCredentialFile(
            valid.toString(), NotificationTelemetry.noop(), base, base + "/token", CLOCK)) {
      assertThat(ok.send(message()).outcome()).isEqualTo(Outcome.SENT);
    }

    var wrongType = dir.resolve("user.json");
    Files.writeString(wrongType, account("authorized_user", pem));
    var garbage = dir.resolve("garbage.json");
    Files.writeString(garbage, "secret-garbage-content");
    var badKey = dir.resolve("badkey.json");
    Files.writeString(badKey, account("service_account", "secret-not-a-key"));
    var missing = dir.resolve("missing.json");

    for (var file : List.of(wrongType, garbage, badKey, missing)) {
      assertThatThrownBy(
              () ->
                  FcmHttpV1Gateway.fromCredentialFile(
                      file.toString(), NotificationTelemetry.noop(), base, base + "/token", CLOCK))
          .isInstanceOf(IllegalArgumentException.class)
          .message()
          .doesNotContain("secret")
          .doesNotContain(EMAIL)
          .doesNotContain("BEGIN");
    }
  }

  private static String account(String type, String pem) throws Exception {
    return JSON.writeValueAsString(
        java.util.Map.of(
            "type", type,
            "project_id", PROJECT,
            "client_email", EMAIL,
            "private_key", pem,
            "token_uri", "https://oauth2.example/token"));
  }
}
