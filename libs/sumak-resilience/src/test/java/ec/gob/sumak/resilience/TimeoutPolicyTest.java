package ec.gob.sumak.resilience;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class TimeoutPolicyTest {
  @Test
  void returnsTheResultWhenFastEnough() {
    assertThat(new TimeoutPolicy("dep", Duration.ofSeconds(2)).execute(() -> 7)).isEqualTo(7);
  }

  @Test
  void timesOutAndInterruptsTheOperation() throws Exception {
    CountDownLatch interrupted = new CountDownLatch(1);
    TimeoutPolicy policy = new TimeoutPolicy("dep", Duration.ofMillis(100));
    assertThatThrownBy(
            () ->
                policy.execute(
                    () -> {
                      try {
                        Thread.sleep(5_000);
                      } catch (InterruptedException e) {
                        interrupted.countDown();
                      }
                      return "late";
                    }))
        .isInstanceOf(OperationTimeoutException.class);
    assertThat(interrupted.await(2, TimeUnit.SECONDS)).isTrue();
  }

  @Test
  void rethrowsTheOperationFailureUnchanged() {
    IllegalStateException boom = new IllegalStateException("boom");
    assertThatThrownBy(
            () ->
                new TimeoutPolicy("dep", Duration.ofSeconds(2))
                    .execute(
                        () -> {
                          throw boom;
                        }))
        .isSameAs(boom);
  }

  @Test
  void propagatesMdcToTheWorkerAndDoesNotLeakIt() {
    MDC.put("correlation_id", "corr-1");
    try {
      AtomicReference<String> seen = new AtomicReference<>();
      new TimeoutPolicy("dep", Duration.ofSeconds(2))
          .run(() -> seen.set(MDC.get("correlation_id")));
      assertThat(seen).hasValue("corr-1");
    } finally {
      MDC.clear();
    }
  }

  @Test
  void callerInterruptionIsRestored() {
    AtomicBoolean flag = new AtomicBoolean();
    Thread.currentThread().interrupt();
    try {
      assertThatThrownBy(
              () ->
                  new TimeoutPolicy("dep", Duration.ofSeconds(2))
                      .execute(
                          () -> {
                            try {
                              Thread.sleep(1_000);
                            } catch (InterruptedException e) {
                              flag.set(true);
                            }
                            return 1;
                          }))
          .isInstanceOf(ResilienceException.class);
      assertThat(Thread.currentThread().isInterrupted()).isTrue();
    } finally {
      Thread.interrupted();
    }
  }

  @Test
  void rejectsNonPositiveTimeouts() {
    assertThatThrownBy(() -> new TimeoutPolicy("dep", Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
