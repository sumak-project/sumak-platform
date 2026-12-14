package ec.gob.sumak.config.adapter.out;

import ec.gob.sumak.config.adapter.ConfigTelemetry;
import ec.gob.sumak.config.application.port.ConfigRuleNotification;
import ec.gob.sumak.config.application.port.NotificationGateway;
import ec.gob.sumak.logging.CorrelationId;
import ec.gob.sumak.support.PinnedTrust;
import io.opentelemetry.api.trace.SpanKind;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.SSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sends one attempt of {@code contracts/openapi-webhooks/notify-telegram-v1.openapi.yaml}. Nothing
 * here logs or returns the URL, a secret or the payload.
 */
public final class SignedWebhookGateway implements NotificationGateway, AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(SignedWebhookGateway.class);
  private static final String TEMPLATE_CODE = "CONFIG_RULE_PUBLISHED";
  private static final String HMAC = "HmacSHA256";
  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
  private static final Duration RESPONSE_TIMEOUT = Duration.ofSeconds(10);
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final URI url;
  private final String credential;
  private final SecretKeySpec key;
  private final Duration responseTimeout;
  private final ConfigTelemetry telemetry;
  private final SecureRandom random = new SecureRandom();
  private final HttpClient client;

  /** Requires an HTTPS URL, a credential and a different signing key. */
  static SignedWebhookGateway secure(String url, String credential, String hmacKey) {
    return secure(url, credential, hmacKey, ConfigTelemetry.noop());
  }

  static SignedWebhookGateway secure(
      String url, String credential, String hmacKey, ConfigTelemetry telemetry) {
    return secure(url, credential, hmacKey, null, telemetry);
  }

  /**
   * Same as above. A non-blank {@code trustedCertificateFile} (PEM, one or more certificates) pins
   * the endpoint: only those certificates are trusted, so an IP or CNAME without a public CA works.
   * Blank means the default public authorities, which is what a real domain needs.
   */
  static SignedWebhookGateway secure(
      String url,
      String credential,
      String hmacKey,
      String trustedCertificateFile,
      ConfigTelemetry telemetry) {
    if (isBlank(url) || isBlank(credential) || isBlank(hmacKey)) {
      throw new IllegalArgumentException(
          "the notification webhook requires a URL, a credential and an HMAC key");
    }
    if (credential.equals(hmacKey)) {
      throw new IllegalArgumentException("the webhook credential and HMAC key must differ");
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
    var gateway =
        new SignedWebhookGateway(
            target,
            credential,
            hmacKey,
            RESPONSE_TIMEOUT,
            telemetry,
            isBlank(trustedCertificateFile) ? null : pinnedContext(trustedCertificateFile));
    LOG.atInfo()
        .addKeyValue("operation", "webhook_configure")
        .log(
            "notification webhook trust: {}",
            isBlank(trustedCertificateFile) ? "default authorities" : "pinned certificate");
    return gateway;
  }

  /** Trust store holding only the certificates of the file; see {@link PinnedTrust}. */
  static SSLContext pinnedContext(String file) {
    return PinnedTrust.contextFor(LOG, file);
  }

  /** Accepts any scheme; production code goes through {@link #secure}. */
  SignedWebhookGateway(URI url, String credential, String hmacKey, Duration responseTimeout) {
    this(url, credential, hmacKey, responseTimeout, ConfigTelemetry.noop());
  }

  SignedWebhookGateway(
      URI url,
      String credential,
      String hmacKey,
      Duration responseTimeout,
      ConfigTelemetry telemetry) {
    this(url, credential, hmacKey, responseTimeout, telemetry, null);
  }

  SignedWebhookGateway(
      URI url,
      String credential,
      String hmacKey,
      Duration responseTimeout,
      ConfigTelemetry telemetry,
      SSLContext trust) {
    // Redirects are not followed, so the credential never leaves the configured endpoint.
    var builder =
        HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NEVER);
    if (trust != null) {
      builder.sslContext(trust);
    }
    this.client = builder.build();
    this.telemetry = Objects.requireNonNull(telemetry, "telemetry");
    this.url = Objects.requireNonNull(url, "url");
    this.credential = Objects.requireNonNull(credential, "credential");
    this.key = new SecretKeySpec(hmacKey.getBytes(StandardCharsets.UTF_8), HMAC);
    this.responseTimeout = Objects.requireNonNull(responseTimeout, "responseTimeout");
  }

  @Override
  public Attempt send(ConfigRuleNotification notification, Instant sentAt) {
    // Outbound span: host only (never the URL, credential or payload).
    var span = telemetry.start("notify_webhook_send", SpanKind.CLIENT, null);
    span.setAttribute("http.request.method", "POST");
    span.setAttribute("server.address", url.getHost());
    try (var current = span.makeCurrent();
        var mdc = telemetry.mdc(span)) {
      var attempt = sendTraced(notification, sentAt);
      span.setAttribute("sumak.webhook.outcome", attempt.outcome().name());
      return attempt;
    } catch (RuntimeException failure) {
      ConfigTelemetry.fail(span, failure);
      throw failure;
    } finally {
      span.end();
    }
  }

  private Attempt sendTraced(ConfigRuleNotification notification, Instant sentAt) {
    var body = body(notification, sentAt, nonce());
    var builder =
        HttpRequest.newBuilder(url)
            .timeout(responseTimeout)
            .header("Content-Type", "application/json")
            .header("X-Sumak-Credential", credential)
            .header("X-Sumak-Signature", sign(body))
            .POST(HttpRequest.BodyPublishers.ofByteArray(body));
    var correlationId = CorrelationId.current();
    if (correlationId != null) {
      builder.header(CorrelationId.HEADER, correlationId);
    }
    telemetry.inject(builder::header);
    var request = builder.build();
    // The request timeout ends at the response headers; the wait below also bounds the body.
    var exchange = client.sendAsync(request, HttpResponse.BodyHandlers.ofString());
    try {
      var response = exchange.get(responseTimeout.toMillis(), TimeUnit.MILLISECONDS);
      var attempt = classify(notification, response.statusCode(), response.body());
      LOG.atDebug()
          .addKeyValue("operation", "webhook_send")
          .log("webhook answered HTTP {}: {}", response.statusCode(), attempt.outcome());
      return attempt;
    } catch (InterruptedException interrupted) {
      exchange.cancel(true);
      Thread.currentThread().interrupt();
      LOG.atWarn()
          .addKeyValue("operation", "webhook_send")
          .addKeyValue("error_code", "INTERRUPTED")
          .log("webhook attempt interrupted");
      return new Attempt(Outcome.RETRY_UNCERTAIN, "INTERRUPTED");
    } catch (TimeoutException timeout) {
      exchange.cancel(true);
      LOG.atWarn()
          .addKeyValue("operation", "webhook_send")
          .addKeyValue("error_code", "TIMEOUT")
          .log("webhook attempt timed out");
      return new Attempt(Outcome.RETRY_UNCERTAIN, "TIMEOUT");
    } catch (ExecutionException failure) {
      var reason = failure.getCause() instanceof IOException ? "NETWORK_ERROR" : "CLIENT_ERROR";
      LOG.atWarn()
          .addKeyValue("operation", "webhook_send")
          .addKeyValue("error_code", reason)
          .log("webhook attempt failed before an answer");
      return new Attempt(Outcome.RETRY_UNCERTAIN, reason);
    }
  }

  @Override
  public void close() {
    client.shutdownNow();
  }

  private static Attempt classify(
      ConfigRuleNotification notification, int status, String response) {
    var reason = "HTTP_" + status;
    return switch (status) {
      case 200 ->
          switch (receiverOutcome(notification, response)) {
            case "SENT" -> new Attempt(Outcome.SENT, "SENT");
            case "FAILED" -> new Attempt(Outcome.FAILED, "RECEIVER_FAILED");
            case "UNKNOWN" -> new Attempt(Outcome.UNKNOWN, "RECEIVER_UNKNOWN");
            default -> new Attempt(Outcome.UNKNOWN, "INVALID_RESPONSE");
          };
      case 429 -> new Attempt(Outcome.RETRY_NOT_SENT, reason);
      case 503 ->
          "RETRY".equals(receiverOutcome(notification, response))
              ? new Attempt(Outcome.RETRY_NOT_SENT, "RECEIVER_RETRY")
              : new Attempt(Outcome.RETRY_UNCERTAIN, reason);
      case 202, 502, 504 -> new Attempt(Outcome.RETRY_UNCERTAIN, reason);
      case 400, 401, 403, 404, 409, 413, 422 -> new Attempt(Outcome.FAILED, reason);
      default -> new Attempt(Outcome.UNKNOWN, reason);
    };
  }

  /** The outcome of a result that answers this delivery, otherwise an empty string. */
  private static String receiverOutcome(ConfigRuleNotification notification, String response) {
    try {
      var result = JSON.readTree(response);
      var sameDelivery =
          notification.deliveryId().toString().equals(result.path("deliveryId").asString(""));
      return sameDelivery ? result.path("outcome").asString("") : "";
    } catch (JacksonException unreadable) {
      return "";
    }
  }

  private static byte[] body(ConfigRuleNotification notification, Instant sentAt, String nonce) {
    var variables = new LinkedHashMap<String, Object>();
    variables.put("ruleCode", notification.ruleCode());
    variables.put("ruleVersion", notification.ruleVersion());
    variables.put("effectiveFrom", notification.effectiveFrom().toString());
    var body = new LinkedHashMap<String, Object>();
    body.put("deliveryId", notification.deliveryId().toString());
    body.put("destinationRef", notification.destinationRef());
    body.put("templateCode", TEMPLATE_CODE);
    body.put("variables", variables);
    body.put("sentAt", sentAt.truncatedTo(ChronoUnit.SECONDS).toString());
    body.put("nonce", nonce);
    return JSON.writeValueAsBytes(body);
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

  private String nonce() {
    var bytes = new byte[16];
    random.nextBytes(bytes);
    return HexFormat.of().formatHex(bytes);
  }

  private static boolean isBlank(String value) {
    return value == null || value.isBlank();
  }
}
