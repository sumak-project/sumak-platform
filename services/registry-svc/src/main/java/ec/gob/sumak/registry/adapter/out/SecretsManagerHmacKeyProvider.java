package ec.gob.sumak.registry.adapter.out;

import ec.gob.sumak.registry.application.port.HmacKeyProvider;
import ec.gob.sumak.registry.application.port.HmacKeyUnavailableException;
import ec.gob.sumak.resilience.Policy;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * HMAC key custody backed by a secret ({@code {"key_id": "...", "pepper": "..."}}), ADR-0025. The
 * pepper is cached for a bounded TTL and never leaves this class. Fail closed: any read or parse
 * failure, or a blank pepper, throws {@link HmacKeyUnavailableException} (the service answers
 * PENDING); an expired pepper is never served stale. Logs carry only the non-secret key id.
 */
public final class SecretsManagerHmacKeyProvider implements HmacKeyProvider {
  private static final Logger LOG = LoggerFactory.getLogger(SecretsManagerHmacKeyProvider.class);
  private static final String ALGORITHM = "HmacSHA256";
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final SecretSource source;
  private final Policy policy;
  private final Clock clock;
  private final Duration ttl;
  private final Object lock = new Object();
  private volatile Loaded loaded;

  SecretsManagerHmacKeyProvider(SecretSource source, Policy policy, Clock clock, Duration ttl) {
    this.source = Objects.requireNonNull(source, "source");
    this.policy = Objects.requireNonNull(policy, "policy");
    this.clock = Objects.requireNonNull(clock, "clock");
    if (ttl == null || ttl.isZero() || ttl.isNegative()) {
      throw new IllegalArgumentException("ttl must be positive");
    }
    this.ttl = ttl;
  }

  @Override
  public String documentHmac(String normalizedDocument) {
    Loaded current = current();
    try {
      Mac mac = Mac.getInstance(ALGORITHM);
      mac.init(current.key());
      return HexFormat.of()
          .formatHex(mac.doFinal(normalizedDocument.getBytes(StandardCharsets.UTF_8)));
    } catch (java.security.GeneralSecurityException e) {
      LOG.atError()
          .addKeyValue("operation", "document_hmac")
          .addKeyValue("error_code", "HMAC_FAILED")
          .log("document HMAC could not be computed");
      throw new HmacKeyUnavailableException();
    }
  }

  private Loaded current() {
    Loaded snapshot = loaded;
    Instant now = clock.instant();
    if (snapshot != null && now.isBefore(snapshot.expiresAt())) {
      return snapshot;
    }
    synchronized (lock) {
      snapshot = loaded;
      now = clock.instant();
      if (snapshot != null && now.isBefore(snapshot.expiresAt())) {
        return snapshot;
      }
      loaded = null;
      loaded = load(now);
      return loaded;
    }
  }

  private Loaded load(Instant now) {
    long start = System.nanoTime();
    LOG.atDebug().addKeyValue("operation", "pepper_load").log("loading the HMAC pepper");
    String raw;
    try {
      raw = policy.execute(source::fetch);
    } catch (RuntimeException e) {
      // The exception text may echo request details: log only its type.
      LOG.atError()
          .addKeyValue("operation", "pepper_load")
          .addKeyValue("error_code", "KEY_CUSTODY_READ_FAILED")
          .addKeyValue("duration_ms", (System.nanoTime() - start) / 1_000_000)
          .log("HMAC pepper could not be read cause={}", e.getClass().getSimpleName());
      throw new HmacKeyUnavailableException();
    }
    Loaded parsed = parse(raw, now.plus(ttl));
    LOG.atInfo()
        .addKeyValue("operation", "pepper_load")
        .addKeyValue("duration_ms", (System.nanoTime() - start) / 1_000_000)
        .log("HMAC pepper loaded key_id={} ttl={}", parsed.keyId(), ttl);
    return parsed;
  }

  private static Loaded parse(String raw, Instant expiresAt) {
    if (raw == null || raw.isBlank()) {
      throw invalid("KEY_CUSTODY_SECRET_EMPTY", "HMAC pepper secret is empty");
    }
    JsonNode root;
    try {
      root = JSON.readTree(raw);
    } catch (RuntimeException e) {
      throw invalid("KEY_CUSTODY_SECRET_MALFORMED", "HMAC pepper secret is not valid JSON");
    }
    String pepper = text(root, "pepper");
    String keyId = text(root, "key_id");
    if (pepper == null || pepper.isBlank() || keyId == null || keyId.isBlank()) {
      throw invalid("KEY_CUSTODY_SECRET_INCOMPLETE", "HMAC pepper secret lacks pepper or key_id");
    }
    return new Loaded(
        new SecretKeySpec(pepper.getBytes(StandardCharsets.UTF_8), ALGORITHM),
        keyId.strip(),
        expiresAt);
  }

  private static String text(JsonNode root, String field) {
    if (root == null || !root.isObject()) {
      return null;
    }
    JsonNode node = root.get(field);
    return node != null && node.isString() ? node.asString() : null;
  }

  private static HmacKeyUnavailableException invalid(String errorCode, String message) {
    LOG.atError()
        .addKeyValue("operation", "pepper_load")
        .addKeyValue("error_code", errorCode)
        .log(message);
    return new HmacKeyUnavailableException();
  }

  /**
   * Holds the key as a {@link SecretKeySpec} (not a raw array); its toString never shows the key.
   */
  private record Loaded(SecretKeySpec key, String keyId, Instant expiresAt) {}
}
