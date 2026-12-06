package ec.gob.sumak.resilience;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.resilience.CircuitBreaker.State;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class CircuitBreakerTest {
  private final MutableClock clock = new MutableClock();
  private final CircuitBreaker breaker =
      new CircuitBreaker(
          "dep",
          new CircuitBreakerConfig(
              3, Duration.ofSeconds(10), 2, t -> !(t instanceof IllegalArgumentException)),
          clock,
          ResilienceTelemetry.noop());

  private void fail() {
    assertThatThrownBy(
            () ->
                breaker.execute(
                    () -> {
                      throw new IllegalStateException("down");
                    }))
        .isInstanceOf(IllegalStateException.class);
  }

  private void succeed() {
    assertThat(breaker.execute(() -> "ok")).isEqualTo("ok");
  }

  private void openIt() {
    fail();
    fail();
    fail();
  }

  @Test
  void staysClosedBelowThresholdAndSuccessResetsTheCount() {
    fail();
    fail();
    succeed();
    fail();
    fail();
    assertThat(breaker.state()).isEqualTo(State.CLOSED);
  }

  @Test
  void opensAfterConsecutiveFailuresAndRejectsWithoutCallingTheOperation() {
    openIt();
    assertThat(breaker.state()).isEqualTo(State.OPEN);
    AtomicInteger calls = new AtomicInteger();
    assertThatThrownBy(() -> breaker.execute(calls::incrementAndGet))
        .isInstanceOf(CircuitOpenException.class);
    assertThat(calls).hasValue(0);
  }

  @Test
  void ignoredExceptionsDoNotCount() {
    for (int i = 0; i < 5; i++) {
      assertThatThrownBy(
              () ->
                  breaker.execute(
                      () -> {
                        throw new IllegalArgumentException("bad input");
                      }))
          .isInstanceOf(IllegalArgumentException.class);
    }
    assertThat(breaker.state()).isEqualTo(State.CLOSED);
  }

  @Test
  void halfOpensAfterOpenDurationAndClosesAfterAllTrialsSucceed() {
    openIt();
    clock.advance(Duration.ofSeconds(9));
    assertThatThrownBy(() -> breaker.execute(() -> "x")).isInstanceOf(CircuitOpenException.class);
    clock.advance(Duration.ofSeconds(1));
    succeed();
    assertThat(breaker.state()).isEqualTo(State.HALF_OPEN);
    succeed();
    assertThat(breaker.state()).isEqualTo(State.CLOSED);
  }

  @Test
  void aFailedTrialReopensAndRestartsTheWait() {
    openIt();
    clock.advance(Duration.ofSeconds(10));
    fail();
    assertThat(breaker.state()).isEqualTo(State.OPEN);
    clock.advance(Duration.ofSeconds(5));
    assertThatThrownBy(() -> breaker.execute(() -> "x")).isInstanceOf(CircuitOpenException.class);
  }

  @Test
  void halfOpenAdmitsOnlyTheConfiguredTrialCalls() {
    openIt();
    clock.advance(Duration.ofSeconds(10));
    // Two trial calls in flight (nested), a third is rejected.
    breaker.execute(
        () ->
            breaker.execute(
                () -> {
                  assertThatThrownBy(() -> breaker.execute(() -> "third"))
                      .isInstanceOf(CircuitOpenException.class);
                  return "inner";
                }));
    assertThat(breaker.state()).isEqualTo(State.CLOSED);
  }

  @Test
  void rejectsInvalidConfigAndNames() {
    assertThatThrownBy(() -> new CircuitBreakerConfig(0, Duration.ofSeconds(1), 1, t -> true))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CircuitBreakerConfig(1, Duration.ZERO, 1, t -> true))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CircuitBreaker("bad name!", CircuitBreakerConfig.defaults()))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
