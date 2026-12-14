package ec.gob.sumak.notification.adapter.in.http;

import ec.gob.sumak.logging.CorrelationId;
import ec.gob.sumak.notification.adapter.NotificationTelemetry;
import ec.gob.sumak.notification.application.NotificationUnavailableException;
import ec.gob.sumak.notification.application.TelegramLinkService;
import io.opentelemetry.api.trace.SpanKind;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code POST /internal/telegram/link}: n8n relays {@code /start <token>} with the chat that sent
 * it. Same signing scheme as the outbound webhook, in the other direction: {@code
 * X-Sumak-Credential} and {@code X-Sumak-Signature: v1=hex(HMAC-SHA256(body))}, body of at most
 * 4096 bytes, constant-time comparisons, fail closed without both secrets. An invalid, used or
 * expired token always answers the same 404, so nothing about a token leaks. Nothing here logs the
 * token, chat id, name, secrets or body.
 */
public final class TelegramLinkEndpoint {
  public static final String PATH = "/internal/telegram/link";
  public static final int MAX_BODY_BYTES = 4096;
  static final String CREDENTIAL_HEADER = "x-sumak-credential";
  static final String SIGNATURE_HEADER = "x-sumak-signature";
  private static final Logger LOG = LoggerFactory.getLogger(TelegramLinkEndpoint.class);
  private static final String OPERATION = "telegram_link_http";
  private static final String HMAC = "HmacSHA256";
  private static final JsonMapper JSON = JsonMapper.builder().build();

  /** Response status and fixed JSON body. */
  public record Reply(int status, String body) {}

  private final TelegramLinkService links;
  private final NotificationTelemetry telemetry;
  private final byte[] credential;
  private final SecretKeySpec key;

  /** Requires a credential and a different signing key. */
  public TelegramLinkEndpoint(
      TelegramLinkService links,
      NotificationTelemetry telemetry,
      String credential,
      String hmacKey) {
    if (isBlank(credential) || isBlank(hmacKey) || credential.equals(hmacKey)) {
      throw new IllegalArgumentException(
          "the inbound link endpoint requires a credential and a different HMAC key");
    }
    this.links = links;
    this.telemetry = telemetry;
    this.credential = credential.getBytes(StandardCharsets.UTF_8);
    this.key = new SecretKeySpec(hmacKey.getBytes(StandardCharsets.UTF_8), HMAC);
  }

  /**
   * @param headers lower-case header names
   * @param body at most {@code MAX_BODY_BYTES + 1} bytes read by the caller
   */
  public Reply handle(String method, String path, Map<String, String> headers, byte[] body) {
    long started = System.nanoTime();
    try (var correlation = CorrelationId.open(headers.get(CorrelationId.HEADER))) {
      var span = telemetry.start("POST " + PATH, SpanKind.SERVER, headers);
      span.setAttribute("http.request.method", method);
      span.setAttribute("url.path", PATH);
      Reply reply;
      try (var current = span.makeCurrent();
          var mdc = telemetry.mdc(span)) {
        reply = dispatch(method, path, headers, body);
        span.setAttribute("http.response.status_code", (long) reply.status());
        LOG.atInfo()
            .addKeyValue("operation", OPERATION)
            .addKeyValue("duration_ms", (System.nanoTime() - started) / 1_000_000)
            .log("link endpoint answered HTTP {}", reply.status());
        return reply;
      } catch (RuntimeException failure) {
        NotificationTelemetry.fail(span, failure);
        LOG.atError()
            .addKeyValue("operation", OPERATION)
            .addKeyValue("error_code", "INTERNAL")
            .log("link endpoint failed: {}", failure.getClass().getSimpleName());
        return error(500, "INTERNAL");
      } finally {
        span.end();
      }
    }
  }

  private Reply dispatch(String method, String path, Map<String, String> headers, byte[] body) {
    if (!PATH.equals(path)) {
      return error(404, "NOT_FOUND");
    }
    if (!"POST".equals(method)) {
      return error(405, "METHOD_NOT_ALLOWED");
    }
    if (body.length > MAX_BODY_BYTES) {
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "PAYLOAD_TOO_LARGE")
          .log("link request rejected: body too large");
      return error(413, "PAYLOAD_TOO_LARGE");
    }
    if (!authentic(headers, body)) {
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "UNAUTHENTICATED")
          .log("link request rejected: missing or invalid credential or signature");
      return error(401, "UNAUTHENTICATED");
    }
    String token;
    String chatId;
    try {
      JsonNode request = JSON.readTree(body);
      JsonNode tokenNode = request.path("token");
      JsonNode chatNode = request.path("chatId");
      if (!request.isObject()
          || !tokenNode.isString()
          || !(chatNode.isString() || chatNode.isIntegralNumber())) {
        return malformed();
      }
      token = tokenNode.asString();
      chatId = chatNode.asString();
    } catch (JacksonException unreadable) {
      return malformed();
    }
    try {
      return switch (links.complete(token, chatId)) {
        case LINKED, ALREADY_LINKED -> new Reply(200, "{\"status\":\"LINKED\"}");
        case INVALID -> error(404, "LINK_INVALID");
      };
    } catch (NotificationUnavailableException unavailable) {
      return error(503, "STORE_UNAVAILABLE");
    }
  }

  private static Reply malformed() {
    LOG.atWarn()
        .addKeyValue("operation", OPERATION)
        .addKeyValue("error_code", "MALFORMED_REQUEST")
        .log("link request rejected: malformed body");
    return error(400, "MALFORMED_REQUEST");
  }

  private boolean authentic(Map<String, String> headers, byte[] body) {
    String presented = headers.getOrDefault(CREDENTIAL_HEADER, "");
    String signature = headers.getOrDefault(SIGNATURE_HEADER, "");
    // Both checks always run, so the answer time does not tell which one failed.
    boolean credentialOk = sameDigest(presented.getBytes(StandardCharsets.UTF_8), credential);
    boolean signatureOk =
        sameDigest(
            signature.getBytes(StandardCharsets.UTF_8),
            sign(body).getBytes(StandardCharsets.UTF_8));
    return credentialOk && signatureOk;
  }

  /** Constant time: both sides are hashed first, so the comparison never depends on the length. */
  private static boolean sameDigest(byte[] left, byte[] right) {
    try {
      var sha = MessageDigest.getInstance("SHA-256");
      return MessageDigest.isEqual(sha.digest(left), sha.digest(right));
    } catch (GeneralSecurityException impossible) {
      throw new IllegalStateException("SHA-256 is required by the platform", impossible);
    }
  }

  private String sign(byte[] body) {
    try {
      var mac = Mac.getInstance(HMAC);
      mac.init(key);
      return "v1=" + HexFormat.of().formatHex(mac.doFinal(body));
    } catch (GeneralSecurityException unavailable) {
      throw new IllegalStateException("cannot sign the link request", unavailable);
    }
  }

  private static Reply error(int status, String code) {
    return new Reply(status, "{\"error\":\"" + code + "\"}");
  }

  private static boolean isBlank(String value) {
    return value == null || value.isBlank();
  }
}
