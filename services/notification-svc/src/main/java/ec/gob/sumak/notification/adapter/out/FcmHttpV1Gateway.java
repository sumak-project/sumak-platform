package ec.gob.sumak.notification.adapter.out;

import ec.gob.sumak.logging.CorrelationId;
import ec.gob.sumak.notification.adapter.NotificationTelemetry;
import ec.gob.sumak.notification.application.port.FcmDispatcher;
import io.opentelemetry.api.trace.SpanKind;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * FCM HTTP v1 gateway (https://fcm.googleapis.com/v1/projects/{id}/messages:send) with a Google
 * service account: it signs the OAuth JWT (RS256) with the JDK and caches the access token, so no
 * vendor SDK is needed. One attempt per {@link #send}; nothing here logs or returns the token, the
 * private key, the access token or the message body. Redirects are not followed.
 */
public final class FcmHttpV1Gateway implements FcmDispatcher, AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(FcmHttpV1Gateway.class);
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String SCOPE = "https://www.googleapis.com/auth/firebase.messaging";
  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
  private static final Duration RESPONSE_TIMEOUT = Duration.ofSeconds(10);
  private static final Duration TOKEN_SKEW = Duration.ofMinutes(5);
  private static final String PEM_BEGIN = "-----BEGIN " + "PRIVATE" + " KEY-----";
  private static final String PEM_END = "-----END " + "PRIVATE" + " KEY-----";
  private static final String FCM_BASE = "https://fcm.googleapis.com";

  private final String projectId;
  private final String clientEmail;
  private final PrivateKey key;
  private final URI tokenUri;
  private final URI sendUri;
  private final NotificationTelemetry telemetry;
  private final Clock clock;
  private final HttpClient client;
  private final Duration responseTimeout;

  private String accessToken;
  private Instant accessTokenExpiry = Instant.EPOCH;

  /** Reads the service account file; fails fast and without echoing its content. */
  static FcmHttpV1Gateway fromCredentialFile(String file, NotificationTelemetry telemetry) {
    return fromCredentialFile(file, telemetry, FCM_BASE, null, Clock.systemUTC());
  }

  static FcmHttpV1Gateway fromCredentialFile(
      String file,
      NotificationTelemetry telemetry,
      String fcmBase,
      String tokenUriOverride,
      Clock clock) {
    JsonNode account;
    try {
      account = JSON.readTree(Files.readString(Path.of(file), StandardCharsets.UTF_8));
    } catch (IOException | RuntimeException failure) {
      throw new IllegalArgumentException("the FCM credential file cannot be read");
    }
    String type = account.path("type").asString("");
    String project = account.path("project_id").asString("");
    String email = account.path("client_email").asString("");
    String pem = account.path("private_key").asString("");
    String tokenUri =
        tokenUriOverride != null ? tokenUriOverride : account.path("token_uri").asString("");
    if (!"service_account".equals(type) || project.isBlank() || email.isBlank() || pem.isBlank()) {
      throw new IllegalArgumentException("the FCM credential is not a service account");
    }
    if (!tokenUri.startsWith("https://") && tokenUriOverride == null) {
      throw new IllegalArgumentException("the FCM token endpoint must use HTTPS");
    }
    PrivateKey privateKey;
    try {
      String body = pem.replace(PEM_BEGIN, "").replace(PEM_END, "").replaceAll("\\s", "");
      privateKey =
          KeyFactory.getInstance("RSA")
              .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(body)));
    } catch (GeneralSecurityException | IllegalArgumentException invalid) {
      throw new IllegalArgumentException("the FCM private key is invalid");
    }
    LOG.atInfo()
        .addKeyValue("operation", "fcm_configure")
        .log("FCM gateway configured for a service account");
    return new FcmHttpV1Gateway(
        project,
        email,
        privateKey,
        URI.create(tokenUri),
        fcmBase,
        RESPONSE_TIMEOUT,
        telemetry,
        clock);
  }

  FcmHttpV1Gateway(
      String projectId,
      String clientEmail,
      PrivateKey key,
      URI tokenUri,
      String fcmBase,
      Duration responseTimeout,
      NotificationTelemetry telemetry,
      Clock clock) {
    this.projectId = Objects.requireNonNull(projectId, "projectId");
    this.clientEmail = Objects.requireNonNull(clientEmail, "clientEmail");
    this.key = Objects.requireNonNull(key, "key");
    this.tokenUri = Objects.requireNonNull(tokenUri, "tokenUri");
    this.sendUri = URI.create(fcmBase + "/v1/projects/" + projectId + "/messages:send");
    this.responseTimeout = Objects.requireNonNull(responseTimeout, "responseTimeout");
    this.telemetry = Objects.requireNonNull(telemetry, "telemetry");
    this.clock = Objects.requireNonNull(clock, "clock");
    this.client =
        HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
  }

  @Override
  public Attempt send(Message message) {
    var span = telemetry.start("notify_fcm_send", SpanKind.CLIENT, null);
    span.setAttribute("http.request.method", "POST");
    span.setAttribute("server.address", sendUri.getHost());
    try (var current = span.makeCurrent();
        var mdc = telemetry.mdc(span)) {
      var attempt = sendTraced(message);
      span.setAttribute("sumak.fcm.outcome", attempt.outcome().name());
      return attempt;
    } catch (RuntimeException failure) {
      NotificationTelemetry.fail(span, failure);
      throw failure;
    } finally {
      span.end();
    }
  }

  private Attempt sendTraced(Message message) {
    String bearer;
    try {
      bearer = accessToken();
    } catch (AuthFailure failure) {
      LOG.atError()
          .addKeyValue("operation", "fcm_send")
          .addKeyValue("error_code", failure.reason)
          .log("FCM access token unavailable");
      // Nothing was sent to the provider, so a later retry is safe.
      return new Attempt(Outcome.RETRY_NOT_SENT, failure.reason);
    }
    byte[] body;
    try {
      body =
          JSON.writeValueAsBytes(
              Map.of(
                  "message",
                  Map.of(
                      "token", message.token(),
                      "notification", Map.of("title", message.title(), "body", message.body()))));
    } catch (JacksonException failure) {
      return new Attempt(Outcome.FAILED, "BAD_PAYLOAD");
    }
    var builder =
        HttpRequest.newBuilder(sendUri)
            .timeout(responseTimeout)
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + bearer)
            .POST(HttpRequest.BodyPublishers.ofByteArray(body));
    var correlationId = CorrelationId.current();
    if (correlationId != null) {
      builder.header(CorrelationId.HEADER, correlationId);
    }
    var exchange = client.sendAsync(builder.build(), HttpResponse.BodyHandlers.ofString());
    try {
      var response = exchange.get(responseTimeout.toMillis(), TimeUnit.MILLISECONDS);
      var attempt = classify(response.statusCode(), response.body());
      LOG.atDebug()
          .addKeyValue("operation", "fcm_send")
          .log("FCM answered HTTP {}: {}", response.statusCode(), attempt.outcome());
      if (response.statusCode() == 401) {
        invalidateAccessToken();
      }
      return attempt;
    } catch (InterruptedException interrupted) {
      exchange.cancel(true);
      Thread.currentThread().interrupt();
      return uncertain("INTERRUPTED");
    } catch (TimeoutException timeout) {
      exchange.cancel(true);
      return uncertain("TIMEOUT");
    } catch (ExecutionException failure) {
      return uncertain(
          failure.getCause() instanceof IOException ? "NETWORK_ERROR" : "CLIENT_ERROR");
    }
  }

  private static Attempt uncertain(String reason) {
    LOG.atWarn()
        .addKeyValue("operation", "fcm_send")
        .addKeyValue("error_code", reason)
        .log("FCM attempt ended without an answer");
    return new Attempt(Outcome.UNKNOWN, reason);
  }

  static Attempt classify(int status, String response) {
    var reason = "HTTP_" + status;
    return switch (status) {
      case 200 -> new Attempt(Outcome.SENT, null);
      case 404 -> new Attempt(Outcome.INVALID_TOKEN, "UNREGISTERED");
      case 400 ->
          isInvalidToken(response)
              ? new Attempt(Outcome.INVALID_TOKEN, "INVALID_TOKEN")
              : new Attempt(Outcome.FAILED, reason);
      case 401, 429, 503 -> new Attempt(Outcome.RETRY_NOT_SENT, reason);
      case 403, 413 -> new Attempt(Outcome.FAILED, reason);
      default ->
          status >= 500
              ? new Attempt(Outcome.UNKNOWN, reason)
              : new Attempt(Outcome.FAILED, reason);
    };
  }

  /** A 400 whose error details name an invalid registration token (never the token itself). */
  private static boolean isInvalidToken(String response) {
    try {
      var details = JSON.readTree(response).path("error").path("details");
      if (details.isArray()) {
        for (JsonNode detail : details) {
          if ("UNREGISTERED".equals(detail.path("errorCode").asString(""))) {
            return true;
          }
        }
      }
      return false;
    } catch (JacksonException unreadable) {
      return false;
    }
  }

  private synchronized void invalidateAccessToken() {
    accessToken = null;
    accessTokenExpiry = Instant.EPOCH;
  }

  private synchronized String accessToken() {
    var now = clock.instant();
    if (accessToken != null && now.isBefore(accessTokenExpiry.minus(TOKEN_SKEW))) {
      return accessToken;
    }
    String assertion;
    try {
      assertion = signedAssertion(now);
    } catch (GeneralSecurityException failure) {
      throw new AuthFailure("JWT_SIGN_ERROR");
    }
    var request =
        HttpRequest.newBuilder(tokenUri)
            .timeout(responseTimeout)
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(
                HttpRequest.BodyPublishers.ofString(
                    "grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer&assertion="
                        + assertion))
            .build();
    try {
      var response =
          client
              .sendAsync(request, HttpResponse.BodyHandlers.ofString())
              .get(responseTimeout.toMillis(), TimeUnit.MILLISECONDS);
      if (response.statusCode() != 200) {
        throw new AuthFailure("TOKEN_HTTP_" + response.statusCode());
      }
      var json = JSON.readTree(response.body());
      String token = json.path("access_token").asString("");
      if (token.isBlank()) {
        throw new AuthFailure("TOKEN_INVALID_RESPONSE");
      }
      accessToken = token;
      accessTokenExpiry = now.plusSeconds(Math.max(60, json.path("expires_in").asLong(3600)));
      return token;
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new AuthFailure("TOKEN_INTERRUPTED");
    } catch (ExecutionException | TimeoutException | JacksonException failure) {
      throw new AuthFailure("TOKEN_UNAVAILABLE");
    }
  }

  private String signedAssertion(Instant now) throws GeneralSecurityException {
    var encoder = Base64.getUrlEncoder().withoutPadding();
    String header =
        encoder.encodeToString(
            "{\"alg\":\"RS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
    String claims =
        encoder.encodeToString(
            JSON.writeValueAsBytes(
                Map.of(
                    "iss", clientEmail,
                    "scope", SCOPE,
                    "aud", tokenUri.toString(),
                    "iat", now.getEpochSecond(),
                    "exp", now.plusSeconds(3600).getEpochSecond())));
    String unsigned = header + "." + claims;
    var signature = Signature.getInstance("SHA256withRSA");
    signature.initSign(key);
    signature.update(unsigned.getBytes(StandardCharsets.US_ASCII));
    return unsigned + "." + encoder.encodeToString(signature.sign());
  }

  @Override
  public void close() {
    client.shutdownNow();
  }

  /** Carries only a reason code; never the response body nor a secret. */
  private static final class AuthFailure extends RuntimeException {
    private final String reason;

    AuthFailure(String reason) {
      super(reason, null, false, false);
      this.reason = reason;
    }
  }
}
