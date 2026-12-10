package ec.gob.sumak.resilience;

import java.time.Clock;
import java.time.Duration;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Composes the standard order, outermost first: retry, circuit breaker, timeout. Each attempt gets
 * its own timeout, every attempt counts for the breaker, and an open circuit is never retried.
 * Retry can be added only when the operation is declared {@link Idempotency#IDEMPOTENT}.
 */
public final class ResiliencePipeline implements Policy {
  private static final Logger LOG = LoggerFactory.getLogger(ResiliencePipeline.class);

  private final String name;
  private final Policy composed;

  private final CircuitBreaker breaker;

  private ResiliencePipeline(String name, Policy composed, CircuitBreaker breaker) {
    this.name = name;
    this.composed = composed;
    this.breaker = breaker;
  }

  /** The pipeline's breaker, for health reporting; null when none was configured. */
  public CircuitBreaker circuitBreaker() {
    return breaker;
  }

  public static Builder builder(String name, Idempotency idempotency) {
    return new Builder(name, idempotency);
  }

  @Override
  public <T> T execute(Supplier<T> operation) {
    LOG.atDebug().addKeyValue("operation", "pipeline").log("Pipeline start name={}", name);
    long start = System.nanoTime();
    try {
      T result = composed.execute(operation);
      LOG.atDebug()
          .addKeyValue("operation", "pipeline")
          .addKeyValue("duration_ms", (System.nanoTime() - start) / 1_000_000)
          .log("Pipeline end name={}", name);
      return result;
    } catch (RuntimeException e) {
      LOG.atInfo()
          .addKeyValue("operation", "pipeline")
          .addKeyValue("duration_ms", (System.nanoTime() - start) / 1_000_000)
          .log("Pipeline failed name={} error={}", name, e.getClass().getName());
      throw e;
    }
  }

  public static final class Builder {
    private final String name;
    private final Idempotency idempotency;
    private ResilienceTelemetry telemetry = ResilienceTelemetry.noop();
    private RetryConfig retry;
    private CircuitBreakerConfig breakerConfig;
    private Clock clock = Clock.systemUTC();
    private Duration timeout;
    private RetryPolicy.Sleeper sleeper = d -> Thread.sleep(d);
    private RetryPolicy.Jitter jitter =
        () -> java.util.concurrent.ThreadLocalRandom.current().nextDouble();

    private Builder(String name, Idempotency idempotency) {
      this.name = PolicyNames.require(name);
      if (idempotency == null) {
        throw new IllegalArgumentException("idempotency must be declared");
      }
      this.idempotency = idempotency;
    }

    public Builder telemetry(ResilienceTelemetry telemetry) {
      this.telemetry = telemetry;
      return this;
    }

    public Builder retry(RetryConfig config) {
      if (idempotency != Idempotency.IDEMPOTENT) {
        LOG.atError()
            .addKeyValue("operation", "pipeline")
            .addKeyValue("error_code", "RETRY_NOT_IDEMPOTENT")
            .log("Retry refused for operation not declared idempotent name={}", name);
        throw new IllegalStateException(
            "retry is allowed only for operations declared Idempotency.IDEMPOTENT");
      }
      this.retry = config;
      return this;
    }

    public Builder circuitBreaker(CircuitBreakerConfig config) {
      this.breakerConfig = config;
      return this;
    }

    public Builder timeout(Duration timeout) {
      this.timeout = timeout;
      return this;
    }

    /** Test seam for a controllable breaker clock. */
    Builder clock(Clock clock) {
      this.clock = clock;
      return this;
    }

    /** Test seam for deterministic backoff. */
    Builder retryTiming(RetryPolicy.Sleeper sleeper, RetryPolicy.Jitter jitter) {
      this.sleeper = sleeper;
      this.jitter = jitter;
      return this;
    }

    public ResiliencePipeline build() {
      Policy composed = null;
      CircuitBreaker breaker =
          breakerConfig == null ? null : new CircuitBreaker(name, breakerConfig, clock, telemetry);
      if (retry != null) {
        composed = new RetryPolicy(name, idempotency, retry, sleeper, jitter, telemetry);
      }
      if (breaker != null) {
        composed = composed == null ? breaker : composed.around(breaker);
      }
      if (timeout != null) {
        Policy t = new TimeoutPolicy(name, timeout, telemetry);
        composed = composed == null ? t : composed.around(t);
      }
      if (composed == null) {
        throw new IllegalStateException("pipeline needs at least one policy");
      }
      LOG.atInfo()
          .addKeyValue("operation", "pipeline")
          .log(
              "Pipeline built name={} idempotency={} retry={} circuit_breaker={} timeout={}",
              name,
              idempotency,
              retry != null,
              breakerConfig != null,
              timeout != null);
      return new ResiliencePipeline(name, composed, breaker);
    }
  }
}
