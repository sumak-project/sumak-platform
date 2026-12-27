package ec.gob.sumak.config.adapter.out;

import ec.gob.sumak.config.application.port.Caller;
import ec.gob.sumak.config.application.port.CallerAuthority;
import ec.gob.sumak.config.application.port.CallerAuthorityUnavailableException;
import ec.gob.sumak.resilience.CircuitBreakerConfig;
import ec.gob.sumak.resilience.CircuitOpenException;
import ec.gob.sumak.resilience.Idempotency;
import ec.gob.sumak.resilience.OperationTimeoutException;
import ec.gob.sumak.resilience.ResiliencePipeline;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import ec.gob.sumak.resilience.RetriesExhaustedException;
import ec.gob.sumak.resilience.RetryConfig;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decorator around {@link IdentityGrpcCallerAuthority}, using {@code libs/sumak-resilience}. The
 * lookup is a read, so it is IDEMPOTENT: timeout per attempt, bounded retry with backoff and a
 * circuit breaker. A rejection ({@code CallerRejectedException}) is an answer from Identity: it is
 * not retried and does not count against the breaker. Every other failure reaches the caller as the
 * existing {@link CallerAuthorityUnavailableException}. The token is never logged.
 */
final class ResilientCallerAuthority implements CallerAuthority {
  private static final Logger LOG = LoggerFactory.getLogger(ResilientCallerAuthority.class);
  private static final String OPERATION = "identity_caller_authority";

  private final CallerAuthority delegate;
  private final ResiliencePipeline pipeline;

  ResilientCallerAuthority(
      CallerAuthority delegate, ResilienceSettings settings, ResilienceTelemetry telemetry) {
    this.delegate = Objects.requireNonNull(delegate, "delegate");
    Objects.requireNonNull(settings, "settings");
    this.pipeline =
        ResiliencePipeline.builder("identity-caller-authority", Idempotency.IDEMPOTENT)
            .telemetry(telemetry)
            .retry(
                new RetryConfig(
                    settings.attempts(),
                    settings.retryDelay(),
                    2.0,
                    settings.retryDelay().multipliedBy(10),
                    ResilientCallerAuthority::isDependencyFailure))
            .circuitBreaker(
                new CircuitBreakerConfig(
                    settings.failureThreshold(),
                    settings.openDuration(),
                    1,
                    ResilientCallerAuthority::isDependencyFailure))
            .timeout(settings.timeout())
            .build();
  }

  private static boolean isDependencyFailure(Throwable failure) {
    return failure instanceof CallerAuthorityUnavailableException
        || failure instanceof OperationTimeoutException;
  }

  @Override
  public Caller authenticate(String accessToken) {
    try {
      return pipeline.execute(() -> delegate.authenticate(accessToken));
    } catch (CircuitOpenException open) {
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "IDENTITY_CIRCUIT_OPEN")
          .log("Identity call refused by the circuit breaker");
      throw new CallerAuthorityUnavailableException();
    } catch (RetriesExhaustedException | OperationTimeoutException failed) {
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "IDENTITY_RETRIES_EXHAUSTED")
          .log("Identity call failed after bounded retries");
      throw new CallerAuthorityUnavailableException();
    }
  }
}
