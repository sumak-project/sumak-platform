package ec.gob.sumak.resilience;

import java.util.function.Supplier;

/**
 * A single resilience concern (retry, circuit breaker, timeout) wrapped around an operation.
 * Policies are small and composable: {@code outer.around(inner)} runs {@code outer} on the outside.
 */
public interface Policy {
  <T> T execute(Supplier<T> operation);

  /** Returns a policy that applies this policy outside and {@code inner} inside. */
  default Policy around(Policy inner) {
    Policy outer = this;
    return new Policy() {
      @Override
      public <T> T execute(Supplier<T> operation) {
        return outer.execute(() -> inner.execute(operation));
      }
    };
  }

  default void run(Runnable operation) {
    execute(
        () -> {
          operation.run();
          return null;
        });
  }
}
