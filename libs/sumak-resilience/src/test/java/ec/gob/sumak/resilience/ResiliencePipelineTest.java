package ec.gob.sumak.resilience;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.resilience.CircuitBreaker.State;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ResiliencePipelineTest {
  private final List<Duration> sleeps = new ArrayList<>();
  private final MutableClock clock = new MutableClock();

  private ResiliencePipeline.Builder base() {
    return ResiliencePipeline.builder("dep", Idempotency.IDEMPOTENT)
        .retry(new RetryConfig(3, Duration.ofMillis(10), 2, Duration.ofMillis(50), t -> true))
        .circuitBreaker(new CircuitBreakerConfig(4, Duration.ofSeconds(5), 1, t -> true))
        .timeout(Duration.ofMillis(200))
        .retryTiming(sleeps::add, () -> 0.5)
        .clock(clock);
  }

  @Test
  void retryWrapsBreakerWrapsTimeout() {
    ResiliencePipeline pipeline = base().build();
    AtomicInteger calls = new AtomicInteger();
    String result =
        pipeline.execute(
            () -> {
              if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("transient");
              }
              return "ok";
            });
    assertThat(result).isEqualTo("ok");
    assertThat(calls).hasValue(2);
    assertThat(pipeline.circuitBreaker().state()).isEqualTo(State.CLOSED);
  }

  @Test
  void eachAttemptHasItsOwnTimeoutAndSlowAttemptsAreRetried() {
    AtomicInteger calls = new AtomicInteger();
    ResiliencePipeline pipeline = base().build();
    assertThatThrownBy(
            () ->
                pipeline.execute(
                    () -> {
                      calls.incrementAndGet();
                      try {
                        Thread.sleep(2_000);
                      } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                      }
                      return "late";
                    }))
        .isInstanceOf(RetriesExhaustedException.class)
        .hasCauseInstanceOf(OperationTimeoutException.class);
    assertThat(calls).hasValue(3);
  }

  @Test
  void anOpenCircuitIsNotRetried() {
    ResiliencePipeline pipeline = base().build();
    // 4 failures in a row open the breaker (two pipeline calls: 3 + 1 attempts).
    for (int i = 0; i < 2; i++) {
      assertThatThrownBy(
              () ->
                  pipeline.execute(
                      () -> {
                        throw new IllegalStateException("down");
                      }))
          .isInstanceOf(ResilienceException.class);
    }
    assertThat(pipeline.circuitBreaker().state()).isEqualTo(State.OPEN);
    sleeps.clear();
    AtomicInteger calls = new AtomicInteger();
    assertThatThrownBy(() -> pipeline.execute(calls::incrementAndGet))
        .isInstanceOf(CircuitOpenException.class);
    assertThat(calls).hasValue(0);
    assertThat(sleeps).isEmpty();
  }

  @Test
  void retryCannotBeAddedToNonIdempotentOperations() {
    assertThatThrownBy(
            () ->
                ResiliencePipeline.builder("pay", Idempotency.NON_IDEMPOTENT)
                    .retry(RetryConfig.defaults()))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void nonIdempotentOperationsStillGetBreakerAndTimeout() {
    ResiliencePipeline pipeline =
        ResiliencePipeline.builder("pay", Idempotency.NON_IDEMPOTENT)
            .circuitBreaker(CircuitBreakerConfig.defaults())
            .timeout(Duration.ofSeconds(1))
            .build();
    assertThat(pipeline.execute(() -> 1)).isEqualTo(1);
  }

  @Test
  void needsAtLeastOnePolicy() {
    assertThatThrownBy(() -> ResiliencePipeline.builder("x", Idempotency.IDEMPOTENT).build())
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void policiesComposeWithAround() {
    List<String> order = new ArrayList<>();
    Policy outer = tag("outer", order);
    Policy inner = tag("inner", order);
    assertThat(outer.around(inner).execute(() -> "v")).isEqualTo("v");
    assertThat(order).containsExactly("outer>", "inner>", "<inner", "<outer");
  }

  private static Policy tag(String name, List<String> order) {
    return new Policy() {
      @Override
      public <T> T execute(java.util.function.Supplier<T> operation) {
        order.add(name + ">");
        try {
          return operation.get();
        } finally {
          order.add("<" + name);
        }
      }
    };
  }
}
