package ec.gob.sumak.notification.adapter.out;

import ec.gob.sumak.logging.CorrelationId;
import ec.gob.sumak.notification.adapter.NotificationTelemetry;
import ec.gob.sumak.notification.application.port.TelegramDispatcher;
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
import java.time.Clock;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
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
 * Sends one attempt of the signed n8n webhook, body v1.3: {@code deliveryId}, {@code
 * destinationRef} ({@code RECIPIENT_CHAT}), {@code chatId}, {@code templateCode}, {@code
 * variables}, {@code sentAt}, {@code nonce}. Headers {@code X-Sumak-Credential} and {@code
 * X-Sumak-Signature: v1=hex(HMAC-SHA256(body))}. Nothing here logs or returns the URL, a secret,
 * the chat id or the payload.
 */
public final class SignedTelegramWebhookGateway implements TelegramDispatcher, AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(SignedTelegramWebhookGateway.class);
  private static final String HMAC = "HmacSHA256";
  private static final String DESTINATION_REF = "RECIPIENT_CHAT";
  static final int MAX_BODY_BYTES = 4096;
  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
  private static final Duration RESPONSE_TIMEOUT = Duration.ofSeconds(10);
  private static final JsonMapper JSON = JsonMapper.builder().build();

  /** Only these variables pass the n8n allowlist; the service keeps snake_case names. */
  private static final Map<String, String> ALLOWED =
      Map.of(
          "occurred_at", "occurredAt",
          "status", "status",
          "rule_code", "ruleCode",
          "rule_version", "ruleVersion",
          "effective_from", "effectiveFrom",
          "name", "name");

  private final URI url;
  private final String credential;
  private final SecretKeySpec key;
  private final Duration responseTimeout;
  private final NotificationTelemetry telemetry;
  private final Clock clock;
  private final SecureRandom random = new SecureRandom();
  private final HttpClient client;

  /** Requires an HTTPS URL, a credential and a different signing key. */
  static SignedTelegramWebhookGateway secure(
      String url,
      String credential,
      String hmacKey,
      String trustedCertificateFile,
      NotificationTelemetry telemetry) {
    if (isBlank(url) || isBlank(credential) || isBlank(hmacKey)) {
      throw new IllegalArgumentException(
          "the n8n webhook requires a URL, a credential and an HMAC key");
    }
    if (credential.equals(hmacKey)) {
      throw new IllegalArgumentException("the webhook credential and HMAC key must differ");
    }
    URI target;
    try {
      target = URI.create(url);
    } catch (IllegalArgumentException invalid) {
      // The parser message would repeat the URL, so it is not chained.
      throw new IllegalArgumentException("the n8n webhook URL is invalid");
    }
    if (!"https".equalsIgnoreCase(target.getScheme()) || target.getHost() == null) {
      throw new IllegalArgumentException("the n8n webhook URL must use HTTPS");
    }
    var gateway =
        new SignedTelegramWebhookGateway(
            target,
            credential,
            hmacKey,
            RESPONSE_TIMEOUT,
            telemetry,
            Clock.systemUTC(),
            isBlank(trustedCertificateFile)
                ? null
                : PinnedTrust.contextFor(LOG, trustedCertificateFile));
    LOG.atInfo()
        .addKeyValue("operation", "webhook_configure")
        .log(
            "n8n webhook trust: {}",
            isBlank(trustedCertificateFile) ? "default authorities" : "pinned certificate");
    return gateway;
  }

  /** Accepts any scheme; production code goes through {@link #secure}. */
  SignedTelegramWebhookGateway(
      URI url,
      String credential,
      String hmacKey,
      Duration responseTimeout,
      NotificationTelemetry telemetry,
      Clock clock,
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
    this.clock = Objects.requireNonNull(clock, "clock");
    this.url = Objects.requireNonNull(url, "url");
    this.credential = Objects.requireNonNull(credential, "credential");
    this.key = new SecretKeySpec(hmacKey.getBytes(StandardCharsets.UTF_8), HMAC);
    this.responseTimeout = Objects.requireNonNull(responseTimeout, "responseTimeout");
  }

  @Override
  public Attempt send(Message message) {
    var span = telemetry.start("notify_telegram_send", SpanKind.CLIENT, null);
    span.setAttribute("http.request.method", "POST");
    span.setAttribute("server.address", url.getHost());
    try (var current = span.makeCurrent();
        var mdc = telemetry.mdc(span)) {
      var attempt = sendTraced(message);
      span.setAttribute("sumak.webhook.outcome", attempt.outcome().name());
      return attempt;
    } catch (RuntimeException failure) {
      NotificationTelemetry.fail(span, failure);
      throw failure;
    } finally {
      span.end();
    }
  }

  private Attempt sendTraced(Message message) {
    byte[] body = body(message);
    if (body.length > MAX_BODY_BYTES) {
      LOG.atWarn()
          .addKeyValue("operation", "webhook_send")
          .addKeyValue("error_code", "BODY_TOO_LARGE")
          .log("webhook body exceeds {} bytes; not sent", MAX_BODY_BYTES);
      return new Attempt(Outcome.FAILED, "BODY_TOO_LARGE");
    }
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
    var exchange = client.sendAsync(builder.build(), HttpResponse.BodyHandlers.ofString());
    try {
      var response = exchange.get(responseTimeout.toMillis(), TimeUnit.MILLISECONDS);
      var attempt = classify(message, response.statusCode(), response.body());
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

  private static Attempt classify(Message message, int status, String response) {
    var reason = "HTTP_" + status;
    return switch (status) {
      case 200 ->
          switch (receiverOutcome(message, response)) {
            case "SENT" -> new Attempt(Outcome.SENT, null);
            case "FAILED" -> new Attempt(Outcome.FAILED, "RECEIVER_FAILED");
            case "UNKNOWN" -> new Attempt(Outcome.UNKNOWN, "RECEIVER_UNKNOWN");
            default -> new Attempt(Outcome.UNKNOWN, "INVALID_RESPONSE");
          };
      case 429 -> new Attempt(Outcome.RETRY_NOT_SENT, reason);
      case 503 ->
          "RETRY".equals(receiverOutcome(message, response))
              ? new Attempt(Outcome.RETRY_NOT_SENT, "RECEIVER_RETRY")
              : new Attempt(Outcome.RETRY_UNCERTAIN, reason);
      case 202, 502, 504 -> new Attempt(Outcome.RETRY_UNCERTAIN, reason);
      case 400, 401, 403, 404, 409, 413, 422 -> new Attempt(Outcome.FAILED, reason);
      default -> new Attempt(Outcome.UNKNOWN, reason);
    };
  }

  /** The outcome of a result that answers this delivery, otherwise an empty string. */
  private static String receiverOutcome(Message message, String response) {
    try {
      var result = JSON.readTree(response);
      var sameDelivery =
          message.deliveryId().toString().equals(result.path("deliveryId").asString(""));
      return sameDelivery ? result.path("outcome").asString("") : "";
    } catch (JacksonException unreadable) {
      return "";
    }
  }

  private byte[] body(Message message) {
    var variables = new LinkedHashMap<String, Object>();
    message
        .variables()
        .forEach(
            (name, value) -> {
              String allowed = ALLOWED.get(name);
              if (allowed != null) {
                variables.put(allowed, value);
              }
            });
    var body = new LinkedHashMap<String, Object>();
    body.put("deliveryId", message.deliveryId().toString());
    body.put("destinationRef", DESTINATION_REF);
    body.put("chatId", message.chatId());
    body.put("templateCode", message.templateCode());
    body.put("variables", variables);
    body.put("sentAt", clock.instant().truncatedTo(ChronoUnit.SECONDS).toString());
    body.put("nonce", nonce());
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
