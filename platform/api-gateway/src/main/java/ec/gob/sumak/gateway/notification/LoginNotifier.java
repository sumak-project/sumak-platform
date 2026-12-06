package ec.gob.sumak.gateway.notification;

import ec.gob.sumak.gateway.logging.GatewayLogs;
import ec.gob.sumak.logging.CorrelationId;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

/**
 * Sends the {@code LOGIN_SUCCEEDED} template of {@code
 * contracts/openapi-webhooks/notify-telegram-v1.openapi.yaml}: only the time of the event, never a
 * user, token or request value. Best effort: one asynchronous attempt, at most one per interval,
 * and no failure reaches the caller. Nothing here logs the URL, a secret or the payload.
 */
final class LoginNotifier implements AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(LoginNotifier.class);
  private static final String HMAC = "HmacSHA256";
  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
  private static final Duration RESPONSE_TIMEOUT = Duration.ofSeconds(10);

  private final URI url;
  private final String credential;
  private final SecretKeySpec key;
  private final Duration minInterval;
  private final Clock clock;
  private final SecureRandom random = new SecureRandom();
  private final AtomicReference<Instant> lastSent = new AtomicReference<>(Instant.MIN);
  private final HttpClient client;

  /** A disabled notifier. */
  private LoginNotifier() {
    this.url = null;
    this.credential = null;
    this.key = null;
    this.minInterval = null;
    this.clock = null;
    this.client = null;
  }

  /** Accepts any scheme; production code goes through {@link #configured}. */
  LoginNotifier(URI url, String credential, String hmacKey, Duration minInterval, Clock clock) {
    this.url = url;
    this.credential = credential;
    this.key = new SecretKeySpec(hmacKey.getBytes(StandardCharsets.UTF_8), HMAC);
    this.minInterval = minInterval;
    this.clock = clock;
    // Redirects are not followed, so the credential never leaves the configured endpoint.
    this.client =
        HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
  }

  /**
   * Disabled when URL, credential and key are all blank. A partial set, a reused key, a negative
   * interval or a URL other than HTTPS fails startup.
   */
  static LoginNotifier configured(
      String url, String credential, String hmacKey, Duration minInterval) {
    if (url.isBlank() && credential.isBlank() && hmacKey.isBlank()) {
      return new LoginNotifier();
    }
    if (url.isBlank() || credential.isBlank() || hmacKey.isBlank()) {
      throw new IllegalArgumentException(
          "the login notification requires a URL, a credential and an HMAC key");
    }
    if (credential.equals(hmacKey)) {
      throw new IllegalArgumentException("the webhook credential and HMAC key must differ");
    }
    if (minInterval.isNegative()) {
      throw new IllegalArgumentException("the notification interval must not be negative");
    }
    URI target;
    try {
      target = URI.create(url);
    } catch (IllegalArgumentException invalid) {
      // The parser message would repeat the URL, so it is not chained.
      throw new IllegalArgumentException("the notification webhook URL is invalid");
    }
    if (!"https".equalsIgnoreCase(target.getScheme()) || target.getHost() == null) {
      throw new IllegalArgumentException("the notification webhook URL must use HTTPS");
    }
    return new LoginNotifier(target, credential, hmacKey, minInterval, Clock.systemUTC());
  }

  boolean enabled() {
    return client != null;
  }

  /** Starts one delivery for the correlation id of the current MDC. */
  void loginSucceeded() {
    loginSucceeded(CorrelationId.current());
  }

  /** Starts one delivery and returns immediately. The id is forwarded and used by async logs. */
  void loginSucceeded(String correlationId) {
    if (!enabled()) {
      return;
    }
    String id = CorrelationId.resolve(correlationId);
    Instant now = clock.instant();
    Instant previous = lastSent.get();
    boolean tooSoon = !previous.equals(Instant.MIN) && now.isBefore(previous.plus(minInterval));
    if (tooSoon || !lastSent.compareAndSet(previous, now)) {
      log(Level.DEBUG, id, null, "login notification skipped reason=RATE_LIMITED");
      return;
    }
    try {
      var body = body(now.truncatedTo(ChronoUnit.SECONDS));
      var request =
          HttpRequest.newBuilder(url)
              .timeout(RESPONSE_TIMEOUT)
              .header("Content-Type", "application/json")
              .header(CorrelationId.HEADER, id)
              .header("X-Sumak-Credential", credential)
              .header("X-Sumak-Signature", sign(body))
              .POST(HttpRequest.BodyPublishers.ofByteArray(body))
              .build();
      client
          .sendAsync(request, HttpResponse.BodyHandlers.discarding())
          .orTimeout(RESPONSE_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
          .whenComplete(
              (response, failure) -> {
                if (failure != null) {
                  log(Level.WARN, id, "NOTIFY_NETWORK_ERROR", "login notification failed");
                } else if (response.statusCode() / 100 == 2) {
                  log(
                      Level.INFO,
                      id,
                      null,
                      "login notification answered status=" + response.statusCode());
                } else {
                  log(
                      Level.WARN,
                      id,
                      "NOTIFY_REJECTED",
                      "login notification answered status=" + response.statusCode());
                }
              });
    } catch (RuntimeException failure) {
      // The message could repeat the URL or a header, so it is not logged.
      log(Level.WARN, id, "NOTIFY_CLIENT_ERROR", "login notification failed");
    }
  }

  private static void log(Level level, String id, String errorCode, String message) {
    GatewayLogs.log(LOG, level, id, "login_notification", errorCode, null, message);
  }

  @Override
  public void close() {
    if (client != null) {
      client.shutdownNow();
    }
  }

  /** Every value has a fixed format, so no escaping is needed. */
  private byte[] body(Instant occurredAt) {
    var nonce = new byte[16];
    random.nextBytes(nonce);
    return """
        {"deliveryId":"%s","destinationRef":"SPRINT1_TEST_CHAT",\
        "templateCode":"LOGIN_SUCCEEDED","variables":{"occurredAt":"%s"},\
        "sentAt":"%s","nonce":"%s"}"""
        .formatted(UUID.randomUUID(), occurredAt, occurredAt, HexFormat.of().formatHex(nonce))
        .getBytes(StandardCharsets.UTF_8);
  }

  private String sign(byte[] body) {
    try {
      var mac = Mac.getInstance(HMAC);
      mac.init(key);
      return "v1=" + HexFormat.of().formatHex(mac.doFinal(body));
    } catch (GeneralSecurityException unavailable) {
      throw new IllegalStateException("cannot sign the webhook request", unavailable);
    }
  }
}
