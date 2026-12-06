package ec.gob.sumak.resilience;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class RetryPolicyTest {
  private final List<Duration> sleeps = new ArrayList<>();
  private final RetryConfig config =
      new RetryConfig(4, Duration.ofMillis(100), 2.0, Duration.ofMillis(300), t -> true);

  private RetryPolicy policy(RetryPolicy.Jitter jitter) {
    return new RetryPolicy(
        "dep", Idempotency.IDEMPOTENT, config, sleeps::add, jitter, ResilienceTelemetry.noop());
  }

  @Test
  void returnsOnFirstSuccessWithoutSleeping() {
    assertThat(policy(() -> 1.0).execute(() -> "ok")).isEqualTo("ok");
    assertThat(sleeps).isEmpty();
  }

  @Test
  void retriesUntilSuccessWithExponentialCappedBackoff() {
    AtomicInteger calls = new AtomicInteger();
    String result =
        policy(() -> 0.999999)
            .execute(
                () -> {
                  if (calls.incrementAndGet() < 4) {
                    throw new IllegalStateException("transient");
                  }
                  return "done";
                });
    assertThat(result).isEqualTo("done");
    assertThat(calls).hasValue(4);
    // ceilings 100, 200, 300 (capped); jitter just below 1 keeps floor(ceiling * j)
    assertThat(sleeps).extracting(Duration::toMillis).containsExactly(99L, 199L, 299L);
  }

  @Test
  void jitterSpreadsDelaysBetweenZeroAndTheCeiling() {
    AtomicInteger calls = new AtomicInteger();
    policy(() -> 0.5)
        .execute(
            () -> {
              if (calls.incrementAndGet() < 3) {
                throw new IllegalStateException("transient");
              }
              return "x";
            });
    assertThat(sleeps).extracting(Duration::toMillis).containsExactly(50L, 100L);
    sleeps.clear();
    AtomicInteger zero = new AtomicInteger();
    policy(() -> 0.0)
        .execute(
            () -> {
              if (zero.incrementAndGet() < 2) {
                throw new IllegalStateException("transient");
              }
              return "x";
            });
    assertThat(sleeps).extracting(Duration::toMillis).containsExactly(0L);
  }

  @Test
  void stopsAtMaxAttemptsAndKeepsTheLastCause() {
    AtomicInteger calls = new AtomicInteger();
    assertThatThrownBy(
            () ->
                policy(() -> 0.5)
                    .execute(
                        () -> {
                          calls.incrementAndGet();
                          throw new IllegalStateException("always");
                        }))
        .isInstanceOfSatisfying(
            RetriesExhaustedException.class,
            e -> {
              assertThat(e.attempts()).isEqualTo(4);
              assertThat(e).hasCauseInstanceOf(IllegalStateException.class);
            });
    assertThat(calls).hasValue(4);
    assertThat(sleeps).hasSize(3);
  }

  @Test
  void doesNotRetryPolicyExceptionsOrFailuresRejectedByThePredicate() {
    AtomicInteger calls = new AtomicInteger();
    assertThatThrownBy(
            () ->
                policy(() -> 0.5)
                    .execute(
                        () -> {
                          calls.incrementAndGet();
                          throw new CircuitOpenException("dep");
                        }))
        .isInstanceOf(CircuitOpenException.class);
    assertThat(calls).hasValue(1);
    assertThat(sleeps).isEmpty();
  }

  @Test
  void refusesNonIdempotentOperations() {
    assertThatThrownBy(() -> new RetryPolicy("pay", Idempotency.NON_IDEMPOTENT, config))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("IDEMPOTENT");
    assertThatThrownBy(() -> new RetryPolicy("pay", null, config))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void interruptedWaitRestoresTheFlagAndStops() {
    RetryPolicy p =
        new RetryPolicy(
            "dep",
            Idempotency.IDEMPOTENT,
            config,
            d -> {
              throw new InterruptedException();
            },
            () -> 0.5,
            ResilienceTelemetry.noop());
    assertThatThrownBy(
            () ->
                p.execute(
                    () -> {
                      throw new IllegalStateException("x");
                    }))
        .isInstanceOf(ResilienceException.class);
    assertThat(Thread.interrupted()).isTrue();
  }

  @Test
  void rejectsInvalidConfig() {
    assertThatThrownBy(
            () -> new RetryConfig(0, Duration.ofMillis(1), 2, Duration.ofMillis(5), t -> true))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> new RetryConfig(3, Duration.ofMillis(10), 2, Duration.ofMillis(5), t -> true))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> new RetryConfig(99, Duration.ofMillis(1), 2, Duration.ofMillis(5), t -> true))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
