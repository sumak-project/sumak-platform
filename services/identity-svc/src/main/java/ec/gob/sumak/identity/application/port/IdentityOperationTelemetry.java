package ec.gob.sumak.identity.application.port;

import java.util.function.Supplier;

/**
 * Observes a use case. Implementations receive no arguments or results, so identifiers and personal
 * data cannot reach telemetry through this port.
 */
public interface IdentityOperationTelemetry {
  <T> T observe(IdentityOperation operation, Supplier<T> action);
}
