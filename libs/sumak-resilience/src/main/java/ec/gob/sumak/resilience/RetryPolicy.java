package ec.gob.sumak.resilience;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Retries a failed operation with exponential backoff and jitter. Constructing it requires the
 * caller to declare {@link Idempotency#IDEMPOTENT}; a non-idempotent operation is rejected.
 */
public final class RetryPolicy implements Policy {
  /** Injectable for tests; the default sleeps the calling thread. */
  @FunctionalInterface
  public interface Sleeper {
    void sleep(Duration duration) throws InterruptedException;
  }

  /** Injectable for tests: returns a jitter factor in [0,1). */
  @FunctionalInterface
  public interface Jitter {
    double next();
  }

  private static final Logger LOG = LoggerFactory.getLogger(RetryPolicy.class);

  private final String name;
  private final RetryConfig config;
  private final Sleeper sleeper;
  private final Jitter jitter;
  private final ResilienceTelemetry telemetry;

  public RetryPolicy(
      String name,
      Idempotency idempotency,
      RetryConfig config,
      Sleeper sleeper,
      Jitter jitter,
      ResilienceTelemetry telemetry) {
    this.name = PolicyNames.require(name);
    if (idempotency != Idempotency.IDEMPOTENT) {
      LOG.atError()
          .addKeyValue("operation", "retry")
          .addKeyValue("error_code", "RETRY_NOT_IDEMPOTENT")
          .log("Retry refused for operation not declared idempotent name={}", name);
      throw new IllegalArgumentException(
          "retry requires an operation declared Idempotency.IDEMPOTENT");
    }
    this.config = config;
    this.sleeper = sleeper;
    this.jitter = jitter;
    this.telemetry = telemetry;
  }

  public RetryPolicy(String name, Idempotency idempotency, RetryConfig config) {
    this(
        name,
        idempotency,
        config,
        d -> Thread.sleep(d),
        () -> ThreadLocalRandom.current().nextDouble(),
        ResilienceTelemetry.noop());
  }

  @Override
  public <T> T execute(Supplier<T> operation) {
    RuntimeException last = null;
    for (int attempt = 1; attempt <= config.maxAttempts(); attempt++) {
      try {
        T result = operation.get();
        if (attempt > 1) {
          LOG.atInfo()
              .addKeyValue("operation", "retry")
              .log("Operation succeeded after retry name={} attempt={}", name, attempt);
        }
        return result;
      } catch (RuntimeException e) {
        last = e;
        if (e instanceof CircuitOpenException || !config.retryOn().test(e)) {
          LOG.atDebug()
              .addKeyValue("operation", "retry")
              .log("Failure not retryable name={} error={}", name, e.getClass().getName());
          throw e;
        }
        if (attempt == config.maxAttempts()) {
          break;
        }
        Duration delay = backoff(attempt);
        LOG.atWarn()
            .addKeyValue("operation", "retry")
            .log(
                "Attempt failed, retrying name={} attempt={} max_attempts={} delay_ms={} error={}",
                name,
                attempt,
                config.maxAttempts(),
                delay.toMillis(),
                e.getClass().getName());
        telemetry.record("retry", name, ResilienceEvent.RETRY_ATTEMPT);
        sleep(delay);
      }
    }
    LOG.atError()
        .addKeyValue("operation", "retry")
        .addKeyValue("error_code", "RETRIES_EXHAUSTED")
        .log(
            "Retries exhausted name={} attempts={} error={}",
            name,
            config.maxAttempts(),
            last.getClass().getName());
    telemetry.record("retry", name, ResilienceEvent.RETRY_EXHAUSTED);
    throw new RetriesExhaustedException(name, config.maxAttempts(), last);
  }

  Duration backoff(int retry) {
    long ceilingMillis = config.ceiling(retry).toMillis();
    return Duration.ofMillis((long) (ceilingMillis * jitter.next()));
  }

  private void sleep(Duration delay) {
    try {
      sleeper.sleep(delay);
    } catch (InterruptedException ie) {
      Thread.currentThread().interrupt();
      LOG.atWarn().addKeyValue("operation", "retry").log("Retry wait interrupted name={}", name);
      throw new ResilienceException("Interrupted while waiting to retry '" + name + "'", ie);
    }
  }
}
