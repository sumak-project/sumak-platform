package ec.gob.sumak.registry.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import ec.gob.sumak.registry.application.port.HmacKeyUnavailableException;
import ec.gob.sumak.resilience.Idempotency;
import ec.gob.sumak.resilience.ResiliencePipeline;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** Synthetic pepper only. The secret source is a fake; no AWS call is made. */
class SecretsManagerHmacKeyProviderTest {
  private static final String PEPPER = "synthetic-pepper-not-a-real-secret";
  private static final String SECRET_JSON =
      "{\"key_id\":\"pepper-v1\",\"pepper\":\"" + PEPPER + "\"}";
  private static final Duration TTL = Duration.ofMinutes(5);

  private final AtomicInteger fetches = new AtomicInteger();
  private final AtomicReference<String> secret = new AtomicReference<>(SECRET_JSON);
  private final AtomicReference<RuntimeException> failure = new AtomicReference<>();
  private final MutableClock clock = new MutableClock();
  private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
  private final Logger logger =
      (Logger) LoggerFactory.getLogger(SecretsManagerHmacKeyProvider.class);

  private SecretsManagerHmacKeyProvider provider;

  @BeforeEach
  void setUp() {
    logger.setLevel(Level.DEBUG);
    logs.start();
    logger.addAppender(logs);
    SecretSource source =
        () -> {
          fetches.incrementAndGet();
          if (failure.get() != null) {
            throw failure.get();
          }
          return secret.get();
        };
    ResiliencePipeline pipeline =
        ResiliencePipeline.builder("registry-pepper-test", Idempotency.IDEMPOTENT)
            .timeout(Duration.ofSeconds(1))
            .build();
    provider = new SecretsManagerHmacKeyProvider(source, pipeline, clock, TTL);
  }

  @AfterEach
  void tearDown() {
    logger.detachAppender(logs);
  }

  @Test
  void computesHexHmacSha256WithThePepper() throws Exception {
    assertThat(provider.documentHmac("1712345678")).isEqualTo(expected("1712345678", PEPPER));
  }

  @Test
  void cachesThePepperUntilTheTtlExpires() {
    provider.documentHmac("A");
    provider.documentHmac("B");
    assertThat(fetches).hasValue(1);

    clock.advance(TTL.plusSeconds(1));
    provider.documentHmac("C");
    assertThat(fetches).hasValue(2);
  }

  @Test
  void refreshesToARotatedPepperAfterTheTtl() throws Exception {
    provider.documentHmac("A");
    secret.set("{\"key_id\":\"pepper-v2\",\"pepper\":\"rotated-synthetic\"}");
    clock.advance(TTL.plusSeconds(1));
    assertThat(provider.documentHmac("A")).isEqualTo(expected("A", "rotated-synthetic"));
  }

  @Test
  void failsClosedWhenTheSecretCannotBeRead() {
    failure.set(new IllegalStateException("boom " + PEPPER));
    assertThatThrownBy(() -> provider.documentHmac("A"))
        .isInstanceOf(HmacKeyUnavailableException.class)
        .hasMessageNotContaining(PEPPER)
        .hasNoCause();
  }

  @Test
  void doesNotServeAStalePepperAfterTheTtlWhenTheRefreshFails() {
    provider.documentHmac("A");
    clock.advance(TTL.plusSeconds(1));
    failure.set(new IllegalStateException("down"));
    assertThatThrownBy(() -> provider.documentHmac("A"))
        .isInstanceOf(HmacKeyUnavailableException.class);
  }

  @Test
  void blankMalformedOrIncompleteSecretsAreUnavailable() {
    for (String bad :
        new String[] {
          null,
          "",
          "   ",
          "not json",
          "{}",
          "{\"key_id\":\"k\"}",
          "{\"key_id\":\"k\",\"pepper\":\"  \"}",
          "{\"pepper\":\"p\"}",
          "[\"pepper\"]"
        }) {
      secret.set(bad);
      clock.advance(TTL.plusSeconds(1));
      assertThatThrownBy(() -> provider.documentHmac("A"))
          .as("secret=%s", bad)
          .isInstanceOf(HmacKeyUnavailableException.class);
    }
  }

  @Test
  void neverLogsThePepperTheDocumentOrTheSecretBody() {
    provider.documentHmac("1712345678");
    failure.set(new IllegalStateException("fail " + PEPPER));
    clock.advance(TTL.plusSeconds(1));
    assertThatThrownBy(() -> provider.documentHmac("1712345678"))
        .isInstanceOf(HmacKeyUnavailableException.class);
    secret.set("{\"key_id\":\"k\",\"pepper\":\"\"}");
    failure.set(null);
    clock.advance(TTL.plusSeconds(1));
    assertThatThrownBy(() -> provider.documentHmac("1712345678"))
        .isInstanceOf(HmacKeyUnavailableException.class);

    assertThat(logs.list).isNotEmpty();
    for (ILoggingEvent e : logs.list) {
      String text = e.getFormattedMessage() + e.getKeyValuePairs() + e.getThrowableProxy();
      assertThat(text)
          .doesNotContain(PEPPER)
          .doesNotContain("1712345678")
          .doesNotContain("pepper\"");
    }
    assertThat(logs.list).anyMatch(e -> e.getLevel() == Level.INFO);
    assertThat(logs.list).anyMatch(e -> e.getLevel() == Level.ERROR);
  }

  @Test
  void constructorRejectsNonPositiveTtl() {
    assertThatThrownBy(
            () ->
                new SecretsManagerHmacKeyProvider(
                    () -> SECRET_JSON,
                    ResiliencePipeline.builder("x-test", Idempotency.IDEMPOTENT)
                        .timeout(Duration.ofSeconds(1))
                        .build(),
                    clock,
                    Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static String expected(String document, String pepper) throws Exception {
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(pepper.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
    return HexFormat.of().formatHex(mac.doFinal(document.getBytes(StandardCharsets.UTF_8)));
  }

  private static final class MutableClock extends Clock {
    private Instant now = Instant.parse("2026-12-29T10:00:00Z");

    void advance(Duration d) {
      now = now.plus(d);
    }

    @Override
    public java.time.ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(java.time.ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
