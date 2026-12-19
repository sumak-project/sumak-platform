package ec.gob.sumak.bffadmin.backend;

import ec.gob.sumak.bffadmin.ApiError;
import ec.gob.sumak.logging.CorrelationId;
import ec.gob.sumak.resilience.CircuitBreakerConfig;
import ec.gob.sumak.resilience.CircuitOpenException;
import ec.gob.sumak.resilience.Idempotency;
import ec.gob.sumak.resilience.ResiliencePipeline;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import ec.gob.sumak.resilience.RetriesExhaustedException;
import ec.gob.sumak.resilience.RetryConfig;
import java.time.Duration;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Circuit breaker and one retry on {@code UNAVAILABLE} for one backend, from {@code
 * libs/sumak-resilience}. Only for idempotent operations: reads, and commands the backend
 * deduplicates by command id. Every attempt stays inside the request deadline of the caller.
 */
public final class ResilientCalls {
  private static final Logger LOG = LoggerFactory.getLogger(ResilientCalls.class);

  private final ResiliencePipeline pipeline;

  /** {@code telemetry} may be {@link ResilienceTelemetry#noop()}. */
  public ResilientCalls(String backend, ResilienceTelemetry telemetry) {
    this.pipeline =
        ResiliencePipeline.builder(backend, Idempotency.IDEMPOTENT)
            .telemetry(telemetry)
            .retry(
                new RetryConfig(
                    2,
                    Duration.ofMillis(100),
                    2.0,
                    Duration.ofMillis(200),
                    failure -> isCode(failure, ApiError.Code.UNAVAILABLE)))
            // Rejections of the request itself say nothing about the health of the backend.
            .circuitBreaker(
                new CircuitBreakerConfig(
                    5,
                    Duration.ofSeconds(10),
                    1,
                    failure ->
                        isCode(failure, ApiError.Code.UNAVAILABLE)
                            || isCode(failure, ApiError.Code.DEADLINE_EXCEEDED)
                            || isCode(failure, ApiError.Code.INTERNAL)))
            .build();
  }

  /** {@code call} is invoked once per attempt and must fail with an {@link ApiError}. */
  public <T> Mono<T> idempotent(CallContext caller, Supplier<Mono<T>> call) {
    return Mono.fromCallable(() -> execute(caller, call)).subscribeOn(Schedulers.boundedElastic());
  }

  private <T> T execute(CallContext caller, Supplier<Mono<T>> call) {
    try (var correlation = CorrelationId.open(caller.correlationId())) {
      return pipeline.execute(() -> call.get().block());
    } catch (RetriesExhaustedException exhausted) {
      if (exhausted.getCause() instanceof ApiError last) {
        throw last;
      }
      throw new ApiError(ApiError.Code.UNAVAILABLE);
    } catch (CircuitOpenException open) {
      LOG.atWarn()
          .addKeyValue("operation", "backend_call")
          .addKeyValue("correlation_id", caller.correlationId())
          .addKeyValue("error_code", ApiError.Code.UNAVAILABLE.name())
          .log("backend call refused by the circuit breaker");
      throw new ApiError(ApiError.Code.UNAVAILABLE);
    }
  }

  private static boolean isCode(Throwable failure, ApiError.Code code) {
    return failure instanceof ApiError error && error.code() == code;
  }
}
