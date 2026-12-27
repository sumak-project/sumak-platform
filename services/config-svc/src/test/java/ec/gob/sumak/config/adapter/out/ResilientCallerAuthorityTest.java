package ec.gob.sumak.config.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.config.application.port.Caller;
import ec.gob.sumak.config.application.port.CallerAuthority;
import ec.gob.sumak.config.application.port.CallerAuthorityUnavailableException;
import ec.gob.sumak.config.application.port.CallerRejectedException;
import ec.gob.sumak.config.application.port.CallerRejectedException.Reason;
import ec.gob.sumak.config.logging.LogCapture;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * SCRUM-355: the Identity lookup is a read, so it is IDEMPOTENT: timeout, retry on unavailability,
 * circuit breaker. A rejection is an answer, not a failure of the dependency.
 */
class ResilientCallerAuthorityTest {
  private static final String SECRET_TOKEN = "synthetic.jwt.value-0001";
  private static final Caller CALLER = new Caller(new UUID(0, 1), List.of());

  private final AtomicInteger calls = new AtomicInteger();

  private ResilientCallerAuthority wrap(CallerAuthority delegate, Duration timeout, int threshold) {
    return new ResilientCallerAuthority(
        delegate,
        new ResilienceSettings(timeout, 3, Duration.ofMillis(1), threshold, Duration.ofSeconds(30)),
        ResilienceTelemetry.noop());
  }

  @Test
  void retriesUnavailabilityBecauseTheReadIsIdempotent() {
    CallerAuthority flaky =
        token -> {
          if (calls.incrementAndGet() < 3) {
            throw new CallerAuthorityUnavailableException();
          }
          return CALLER;
        };
    assertThat(wrap(flaky, Duration.ofSeconds(2), 10).authenticate(SECRET_TOKEN)).isEqualTo(CALLER);
    assertThat(calls).hasValue(3);
  }

  @Test
  void aRejectionIsNeverRetriedNorCountedByTheBreaker() {
    CallerAuthority rejecting =
        token -> {
          calls.incrementAndGet();
          throw new CallerRejectedException(Reason.UNAUTHENTICATED);
        };
    var authority = wrap(rejecting, Duration.ofSeconds(2), 1);
    for (int i = 0; i < 3; i++) {
      assertThatThrownBy(() -> authority.authenticate(SECRET_TOKEN))
          .isInstanceOf(CallerRejectedException.class);
    }
    assertThat(calls).hasValue(3);
  }

  @Test
  void exhaustedRetriesFailWithTheExistingDomainErrorAndLogError() {
    CallerAuthority down =
        token -> {
          calls.incrementAndGet();
          throw new CallerAuthorityUnavailableException();
        };
    try (var capture = new LogCapture()) {
      assertThatThrownBy(() -> wrap(down, Duration.ofSeconds(2), 10).authenticate(SECRET_TOKEN))
          .isInstanceOf(CallerAuthorityUnavailableException.class);
      assertThat(calls).hasValue(3);
      assertThat(capture.output())
          .contains("\"level\":\"ERROR\"")
          .contains("\"operation\":\"identity_caller_authority\"")
          .contains("\"error_code\":\"IDENTITY_RETRIES_EXHAUSTED\"")
          .doesNotContain(SECRET_TOKEN);
    }
  }

  @Test
  void aHungCallTimesOutAsUnavailable() {
    CallerAuthority hung =
        token -> {
          calls.incrementAndGet();
          try {
            Thread.sleep(5_000);
          } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
          }
          return CALLER;
        };
    assertThatThrownBy(() -> wrap(hung, Duration.ofMillis(50), 100).authenticate(SECRET_TOKEN))
        .isInstanceOf(CallerAuthorityUnavailableException.class);
  }

  @Test
  void circuitOpensAfterConfiguredFailuresFailsFastAndWarns() {
    CallerAuthority down =
        token -> {
          calls.incrementAndGet();
          throw new CallerAuthorityUnavailableException();
        };
    var authority = wrap(down, Duration.ofSeconds(2), 3);
    assertThatThrownBy(() -> authority.authenticate(SECRET_TOKEN))
        .isInstanceOf(CallerAuthorityUnavailableException.class);
    int opened = calls.get();
    assertThat(opened).isEqualTo(3);
    try (var capture = new LogCapture()) {
      assertThatThrownBy(() -> authority.authenticate(SECRET_TOKEN))
          .isInstanceOf(CallerAuthorityUnavailableException.class);
      assertThat(capture.output())
          .contains("\"level\":\"WARN\"")
          .contains("\"error_code\":\"IDENTITY_CIRCUIT_OPEN\"")
          .doesNotContain(SECRET_TOKEN);
    }
    assertThat(calls).hasValue(opened);
  }
}
