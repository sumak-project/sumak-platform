package ec.gob.sumak.resilience;

import java.time.Clock;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Thread-safe three-state circuit breaker (CLOSED, OPEN, HALF_OPEN). */
public final class CircuitBreaker implements Policy {
  public enum State {
    CLOSED,
    OPEN,
    HALF_OPEN
  }

  private static final Logger LOG = LoggerFactory.getLogger(CircuitBreaker.class);

  private final String name;
  private final CircuitBreakerConfig config;
  private final Clock clock;
  private final ResilienceTelemetry telemetry;

  private State state = State.CLOSED;
  private int consecutiveFailures;
  private int halfOpenInFlight;
  private int halfOpenSuccesses;
  private long openedAtMillis;

  public CircuitBreaker(
      String name, CircuitBreakerConfig config, Clock clock, ResilienceTelemetry telemetry) {
    this.name = PolicyNames.require(name);
    this.config = config;
    this.clock = clock;
    this.telemetry = telemetry;
  }

  public CircuitBreaker(String name, CircuitBreakerConfig config) {
    this(name, config, Clock.systemUTC(), ResilienceTelemetry.noop());
  }

  public String name() {
    return name;
  }

  public synchronized State state() {
    return state;
  }

  @Override
  public <T> T execute(Supplier<T> operation) {
    acquire();
    T result;
    try {
      result = operation.get();
    } catch (RuntimeException | Error e) {
      onFailure(e);
      throw e;
    }
    onSuccess();
    return result;
  }

  private synchronized void acquire() {
    if (state == State.OPEN) {
      if (clock.millis() - openedAtMillis >= config.openDuration().toMillis()) {
        transition(State.HALF_OPEN);
      } else {
        reject();
      }
    }
    if (state == State.HALF_OPEN) {
      if (halfOpenInFlight >= config.halfOpenCalls()) {
        reject();
      }
      halfOpenInFlight++;
    }
  }

  private void reject() {
    LOG.atDebug()
        .addKeyValue("operation", "circuit_breaker")
        .log("Call rejected by circuit breaker name={} state={}", name, state);
    telemetry.record("circuit_breaker", name, ResilienceEvent.CIRCUIT_REJECTED);
    throw new CircuitOpenException(name);
  }

  private synchronized void onSuccess() {
    if (state == State.HALF_OPEN) {
      halfOpenInFlight--;
      halfOpenSuccesses++;
      if (halfOpenSuccesses >= config.halfOpenCalls()) {
        transition(State.CLOSED);
      }
    } else if (state == State.CLOSED) {
      consecutiveFailures = 0;
    }
  }

  private synchronized void onFailure(Throwable error) {
    boolean counts = config.recordFailure().test(error);
    LOG.atDebug()
        .addKeyValue("operation", "circuit_breaker")
        .log(
            "Operation failed name={} state={} counted={} error={}",
            name,
            state,
            counts,
            error.getClass().getName());
    if (state == State.HALF_OPEN) {
      halfOpenInFlight--;
      if (counts) {
        transition(State.OPEN);
      }
    } else if (state == State.CLOSED) {
      if (!counts) {
        return;
      }
      consecutiveFailures++;
      if (consecutiveFailures >= config.failureThreshold()) {
        transition(State.OPEN);
      }
    }
  }

  private void transition(State next) {
    State previous = state;
    state = next;
    consecutiveFailures = 0;
    halfOpenInFlight = 0;
    halfOpenSuccesses = 0;
    switch (next) {
      case OPEN -> {
        openedAtMillis = clock.millis();
        LOG.atWarn()
            .addKeyValue("operation", "circuit_breaker")
            .log("Circuit breaker opened name={} from={}", name, previous);
        telemetry.record("circuit_breaker", name, ResilienceEvent.CIRCUIT_OPENED);
      }
      case HALF_OPEN -> {
        LOG.atInfo()
            .addKeyValue("operation", "circuit_breaker")
            .log("Circuit breaker half-open name={} from={}", name, previous);
        telemetry.record("circuit_breaker", name, ResilienceEvent.CIRCUIT_HALF_OPEN);
      }
      case CLOSED -> {
        LOG.atInfo()
            .addKeyValue("operation", "circuit_breaker")
            .log("Circuit breaker closed name={} from={}", name, previous);
        telemetry.record("circuit_breaker", name, ResilienceEvent.CIRCUIT_CLOSED);
      }
    }
  }
}
