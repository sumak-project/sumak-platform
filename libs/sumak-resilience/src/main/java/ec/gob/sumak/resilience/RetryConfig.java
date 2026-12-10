package ec.gob.sumak.resilience;

import java.time.Duration;
import java.util.function.Predicate;

/**
 * Exponential backoff with full jitter: attempt {@code n} waits a random time in {@code [0,
 * min(maxDelay, initialDelay * multiplier^(n-1))]}. {@code retryOn} selects retryable failures; a
 * {@link CircuitOpenException} is never retried, whatever the predicate says.
 */
public record RetryConfig(
    int maxAttempts,
    Duration initialDelay,
    double multiplier,
    Duration maxDelay,
    Predicate<Throwable> retryOn) {

  public RetryConfig {
    if (maxAttempts < 1 || maxAttempts > 10) {
      throw new IllegalArgumentException("maxAttempts must be in [1,10]");
    }
    if (initialDelay == null || initialDelay.isNegative()) {
      throw new IllegalArgumentException("initialDelay must not be negative");
    }
    if (multiplier < 1.0) {
      throw new IllegalArgumentException("multiplier must be >= 1");
    }
    if (maxDelay == null || maxDelay.compareTo(initialDelay) < 0) {
      throw new IllegalArgumentException("maxDelay must be >= initialDelay");
    }
    if (retryOn == null) {
      throw new IllegalArgumentException("retryOn must not be null");
    }
  }

  /** 3 attempts, 100 ms initial delay, x2, capped at 2 s, any failure except an open circuit. */
  public static RetryConfig defaults() {
    return new RetryConfig(3, Duration.ofMillis(100), 2.0, Duration.ofSeconds(2), t -> true);
  }

  /** Upper bound of the jittered delay before retry number {@code retry} (1-based). */
  Duration ceiling(int retry) {
    double millis = initialDelay.toMillis() * Math.pow(multiplier, retry - 1);
    return Duration.ofMillis((long) Math.min(maxDelay.toMillis(), millis));
  }
}
