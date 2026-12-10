package ec.gob.sumak.resilience;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Duration;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * Failure messages carry synthetic sensitive values; the library may log exception class names
 * only, never messages, operation results or arguments.
 */
class ResilienceSecurityTest {
  private static final String JWT =
      "eyJ" + "hbGciOiJIUzI1NiJ9" + "." + "eyJzdWIiOiJ4In0" + ".sig_x";
  private static final String CEDULA = "17" + "12345678";
  private static final String SECRET = "password" + "=hunter2";

  private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
  private Logger logger;

  @BeforeEach
  void attach() {
    logger = (Logger) LoggerFactory.getLogger("ec.gob.sumak.resilience");
    logger.setLevel(Level.DEBUG);
    appender.start();
    logger.addAppender(appender);
  }

  @AfterEach
  void detach() {
    logger.detachAppender(appender);
    appender.stop();
  }

  @Test
  void logsNeverContainExceptionMessagesOrOperationData() {
    MutableClock clock = new MutableClock();
    ResiliencePipeline pipeline =
        ResiliencePipeline.builder("dep", Idempotency.IDEMPOTENT)
            .retry(new RetryConfig(2, Duration.ofMillis(1), 1, Duration.ofMillis(1), t -> true))
            .circuitBreaker(new CircuitBreakerConfig(2, Duration.ofSeconds(1), 1, t -> true))
            .timeout(Duration.ofSeconds(1))
            .clock(clock)
            .build();
    for (int i = 0; i < 3; i++) {
      try {
        pipeline.execute(
            () -> {
              throw new IllegalStateException("Bearer " + JWT + " cedula " + CEDULA + " " + SECRET);
            });
      } catch (RuntimeException expected) {
        // failures are expected; only the log output matters here
      }
    }
    String all =
        appender.list.stream()
            .map(
                e ->
                    e.getFormattedMessage()
                        + " "
                        + e.getKeyValuePairs()
                        + " "
                        + e.getThrowableProxy())
            .collect(Collectors.joining("\n"));
    assertThat(all).isNotEmpty();
    assertThat(all).doesNotContain(JWT).doesNotContain(CEDULA).doesNotContain("hunter2");
    assertThat(appender.list).extracting(ILoggingEvent::getLevel).contains(Level.WARN, Level.ERROR);
  }

  @Test
  void policyNamesCannotInjectLogContent() {
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> new TimeoutPolicy("a\nlevel=ERROR " + CEDULA, Duration.ofSeconds(1)))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
