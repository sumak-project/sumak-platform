package ec.gob.sumak.identity.infrastructure.telemetry;

import ec.gob.sumak.identity.application.port.AccountNotFoundException;
import ec.gob.sumak.identity.application.port.AuthorizationDeniedException;
import ec.gob.sumak.identity.application.port.IdempotencyConflictException;
import ec.gob.sumak.identity.application.port.IdentityAlreadyLinkedException;
import ec.gob.sumak.identity.application.port.IdentityOperation;
import ec.gob.sumak.identity.application.port.IdentityOperationTelemetry;
import ec.gob.sumak.identity.application.port.OptimisticConcurrencyException;
import ec.gob.sumak.identity.application.port.ProviderSessionTerminationException;
import ec.gob.sumak.identity.application.port.StaffSubjectNotProvisionedException;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

/**
 * One timer, span and completion log per use case. Only enum values leave this class: the failure
 * itself is never attached to the observation or the log, because exception messages may carry
 * identifiers.
 */
public final class ObservedIdentityOperationTelemetry implements IdentityOperationTelemetry {
  public static final String OBSERVATION_NAME = "identity.operation";

  private static final Logger LOG = LoggerFactory.getLogger(OBSERVATION_NAME);

  private final ObservationRegistry observations;

  public ObservedIdentityOperationTelemetry(ObservationRegistry observations) {
    this.observations = Objects.requireNonNull(observations, "observations");
  }

  @Override
  public <T> T observe(IdentityOperation operation, Supplier<T> action) {
    var observation =
        Observation.createNotStarted(OBSERVATION_NAME, observations)
            .contextualName("identity " + operation.name())
            .lowCardinalityKeyValue("operation", operation.name())
            .start();
    long started = System.nanoTime();
    LOG.atDebug().addKeyValue("operation", operation.name()).log("identity operation started");
    // Anything that leaves without a classification, including an Error, is internal.
    var error = IdentityErrorCode.INTERNAL;
    try (var scope = observation.openScope()) {
      try {
        T result = action.get();
        error = IdentityErrorCode.NONE;
        return result;
      } catch (RuntimeException failure) {
        error = classify(failure);
        throw failure;
      } finally {
        String outcome = error == IdentityErrorCode.NONE ? "SUCCESS" : "FAILURE";
        observation
            .lowCardinalityKeyValue("outcome", outcome)
            .lowCardinalityKeyValue("error_code", error.name());
        // Logged inside the scope so the line carries the trace identifiers.
        LOG.atLevel(level(error))
            .addKeyValue("operation", operation.name())
            .addKeyValue("outcome", outcome)
            .addKeyValue("error_code", error.name())
            .addKeyValue("duration_ms", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started))
            .log("identity operation completed");
      }
    } finally {
      observation.stop();
    }
  }

  private static Level level(IdentityErrorCode error) {
    return switch (error) {
      case NONE -> Level.INFO;
      case INTERNAL -> Level.ERROR;
      default -> Level.WARN;
    };
  }

  /** Shared with transport adapters so that logs and responses classify failures alike. */
  public static IdentityErrorCode classify(RuntimeException failure) {
    return switch (failure) {
      case AuthorizationDeniedException e -> IdentityErrorCode.AUTHORIZATION_DENIED;
      case AccountNotFoundException e -> IdentityErrorCode.ACCOUNT_NOT_FOUND;
      case IdempotencyConflictException e -> IdentityErrorCode.IDEMPOTENCY_CONFLICT;
      case OptimisticConcurrencyException e -> IdentityErrorCode.VERSION_CONFLICT;
      case IdentityAlreadyLinkedException e -> IdentityErrorCode.IDENTITY_ALREADY_LINKED;
      case StaffSubjectNotProvisionedException e -> IdentityErrorCode.SUBJECT_NOT_PROVISIONED;
      case ProviderSessionTerminationException e -> IdentityErrorCode.SESSION_TERMINATION_FAILED;
      case IllegalArgumentException e -> IdentityErrorCode.INVALID_REQUEST;
      // Adapters wrap technical failures with a cause; domain rejections have none.
      case IllegalStateException e when e.getCause() == null -> IdentityErrorCode.INVALID_STATE;
      default -> IdentityErrorCode.INTERNAL;
    };
  }
}
