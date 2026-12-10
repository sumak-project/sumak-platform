package ec.gob.sumak.resilience;

import io.opentelemetry.context.Context;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * Runs the operation on a virtual thread and gives up after {@code timeout}, interrupting it. The
 * caller's MDC (correlation_id, trace_id) and OpenTelemetry context are propagated to that thread.
 * The operation must honour interruption (blocking I/O with its own client timeout) to stop early.
 */
public final class TimeoutPolicy implements Policy {
  private static final Logger LOG = LoggerFactory.getLogger(TimeoutPolicy.class);
  private static final ExecutorService EXECUTOR =
      Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("sumak-timeout-", 0).factory());

  private final String name;
  private final Duration timeout;
  private final ResilienceTelemetry telemetry;

  public TimeoutPolicy(String name, Duration timeout, ResilienceTelemetry telemetry) {
    this.name = PolicyNames.require(name);
    if (timeout == null || timeout.isNegative() || timeout.isZero()) {
      throw new IllegalArgumentException("timeout must be positive");
    }
    this.timeout = timeout;
    this.telemetry = telemetry;
  }

  public TimeoutPolicy(String name, Duration timeout) {
    this(name, timeout, ResilienceTelemetry.noop());
  }

  @Override
  public <T> T execute(Supplier<T> operation) {
    Map<String, String> mdc = MDC.getCopyOfContextMap();
    Future<T> future =
        EXECUTOR.submit(
            Context.current()
                .wrap(
                    () -> {
                      if (mdc != null) {
                        MDC.setContextMap(mdc);
                      }
                      try {
                        return operation.get();
                      } finally {
                        MDC.clear();
                      }
                    }));
    try {
      T result = future.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
      LOG.atDebug()
          .addKeyValue("operation", "timeout")
          .log("Operation completed within timeout name={}", name);
      return result;
    } catch (TimeoutException e) {
      future.cancel(true);
      LOG.atWarn()
          .addKeyValue("operation", "timeout")
          .addKeyValue("error_code", "OPERATION_TIMEOUT")
          .log("Operation timed out name={} timeout_ms={}", name, timeout.toMillis());
      telemetry.record("timeout", name, ResilienceEvent.TIMEOUT);
      throw new OperationTimeoutException(name, timeout);
    } catch (InterruptedException e) {
      future.cancel(true);
      Thread.currentThread().interrupt();
      LOG.atWarn()
          .addKeyValue("operation", "timeout")
          .log("Caller interrupted while waiting name={}", name);
      throw new ResilienceException("Interrupted while waiting for '" + name + "'", e);
    } catch (ExecutionException e) {
      Throwable cause = e.getCause();
      if (cause instanceof RuntimeException re) {
        throw re;
      }
      if (cause instanceof Error err) {
        throw err;
      }
      throw new ResilienceException("Operation '" + name + "' failed", cause);
    }
  }
}
