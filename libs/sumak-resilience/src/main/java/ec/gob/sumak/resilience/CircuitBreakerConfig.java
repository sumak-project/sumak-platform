package ec.gob.sumak.resilience;

import java.time.Duration;
import java.util.function.Predicate;

/**
 * Consecutive-failure breaker settings. {@code failureThreshold} failures in a row open the
 * circuit; after {@code openDuration} up to {@code halfOpenCalls} trial calls are admitted and all
 * must succeed to close it again. {@code recordFailure} decides which exceptions count.
 */
public record CircuitBreakerConfig(
    int failureThreshold,
    Duration openDuration,
    int halfOpenCalls,
    Predicate<Throwable> recordFailure) {

  public CircuitBreakerConfig {
    if (failureThreshold < 1) {
      throw new IllegalArgumentException("failureThreshold must be >= 1");
    }
    if (openDuration == null || openDuration.isNegative() || openDuration.isZero()) {
      throw new IllegalArgumentException("openDuration must be positive");
    }
    if (halfOpenCalls < 1) {
      throw new IllegalArgumentException("halfOpenCalls must be >= 1");
    }
    if (recordFailure == null) {
      throw new IllegalArgumentException("recordFailure must not be null");
    }
  }

  /** 5 consecutive failures, 30 s open, 2 trial calls, every exception counts. */
  public static CircuitBreakerConfig defaults() {
    return new CircuitBreakerConfig(5, Duration.ofSeconds(30), 2, t -> true);
  }
}
