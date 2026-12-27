package ec.gob.sumak.identity.infrastructure.oidc;

import ec.gob.sumak.identity.application.CitizenRegistration;
import ec.gob.sumak.identity.application.port.CitizenProvider;
import ec.gob.sumak.identity.application.port.IdentityProviderSessions;
import ec.gob.sumak.identity.application.port.ProviderSessionTerminationException;
import ec.gob.sumak.identity.domain.OidcIdentity;
import ec.gob.sumak.resilience.CircuitBreakerConfig;
import ec.gob.sumak.resilience.CircuitOpenException;
import ec.gob.sumak.resilience.Idempotency;
import ec.gob.sumak.resilience.OperationTimeoutException;
import ec.gob.sumak.resilience.ResiliencePipeline;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import ec.gob.sumak.resilience.RetriesExhaustedException;
import ec.gob.sumak.resilience.RetryConfig;
import java.time.Duration;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decorator (ports and adapters) around the Keycloak administration adapter, using {@code
 * libs/sumak-resilience} as {@code ResilientCalls} of bff-admin does.
 *
 * <ul>
 *   <li>{@link #terminateSessions} is IDEMPOTENT (repeating it for a subject without sessions
 *       succeeds): timeout per attempt, bounded retry with backoff, circuit breaker.
 *   <li>{@link #create} is NON_IDEMPOTENT (a repeated {@code POST /users} would duplicate or
 *       conflict): timeout and circuit breaker only; it is never retried.
 * </ul>
 *
 * Failures reach the callers as the exceptions the ports already declare, so no domain code
 * changes. Only the policy name and error codes are logged; never a subject, token or secret.
 */
public final class ResilientKeycloakProvider implements IdentityProviderSessions, CitizenProvider {
  private static final Logger LOG = LoggerFactory.getLogger(ResilientKeycloakProvider.class);

  /** Per-environment tuning; every field comes from properties with safe defaults. */
  public record Settings(
      Duration sessionsTimeout,
      int sessionsAttempts,
      Duration createTimeout,
      Duration retryDelay,
      int failureThreshold,
      Duration openDuration) {
    /** A termination makes two HTTP calls of 2 s, a registration up to five. */
    public static Settings defaults() {
      return new Settings(
          Duration.ofSeconds(6),
          2,
          Duration.ofSeconds(12),
          Duration.ofMillis(200),
          5,
          Duration.ofSeconds(30));
    }
  }

  private final IdentityProviderSessions sessions;
  private final CitizenProvider citizens;
  private final ResiliencePipeline terminate;
  private final ResiliencePipeline register;

  public ResilientKeycloakProvider(
      IdentityProviderSessions sessions,
      CitizenProvider citizens,
      Settings settings,
      ResilienceTelemetry telemetry) {
    this.sessions = Objects.requireNonNull(sessions, "sessions");
    this.citizens = Objects.requireNonNull(citizens, "citizens");
    Objects.requireNonNull(settings, "settings");
    this.terminate =
        ResiliencePipeline.builder("keycloak-admin-sessions", Idempotency.IDEMPOTENT)
            .telemetry(telemetry)
            .retry(
                new RetryConfig(
                    settings.sessionsAttempts(),
                    settings.retryDelay(),
                    2.0,
                    settings.retryDelay().multipliedBy(10),
                    ResilientKeycloakProvider::isProviderFailure))
            .circuitBreaker(breaker(settings))
            .timeout(settings.sessionsTimeout())
            .build();
    this.register =
        ResiliencePipeline.builder("keycloak-admin-register", Idempotency.NON_IDEMPOTENT)
            .telemetry(telemetry)
            .circuitBreaker(breaker(settings))
            .timeout(settings.createTimeout())
            .build();
  }

  private static CircuitBreakerConfig breaker(Settings settings) {
    return new CircuitBreakerConfig(
        settings.failureThreshold(),
        settings.openDuration(),
        1,
        ResilientKeycloakProvider::isProviderFailure);
  }

  /** Only infrastructure failures count; a {@code false} answer is the provider's decision. */
  private static boolean isProviderFailure(Throwable failure) {
    return failure instanceof ProviderSessionTerminationException
        || failure instanceof OperationTimeoutException;
  }

  @Override
  public void terminateSessions(OidcIdentity identity) {
    try {
      terminate.run(() -> sessions.terminateSessions(identity));
    } catch (CircuitOpenException open) {
      LOG.atWarn()
          .addKeyValue("operation", "identity.oidc.terminate_sessions")
          .addKeyValue("error_code", "KEYCLOAK_CIRCUIT_OPEN")
          .log("provider session termination refused by the circuit breaker");
      throw new ProviderSessionTerminationException();
    } catch (RetriesExhaustedException | OperationTimeoutException failed) {
      LOG.atError()
          .addKeyValue("operation", "identity.oidc.terminate_sessions")
          .addKeyValue("error_code", "KEYCLOAK_UNAVAILABLE")
          .log("provider session termination failed after bounded retries");
      throw new ProviderSessionTerminationException();
    }
  }

  @Override
  public boolean create(CitizenRegistration registration) {
    try {
      return register.execute(() -> citizens.create(registration));
    } catch (CircuitOpenException open) {
      LOG.atWarn()
          .addKeyValue("operation", "identity.oidc.register_citizen")
          .addKeyValue("error_code", "KEYCLOAK_CIRCUIT_OPEN")
          .log("citizen registration refused by the circuit breaker");
      return false;
    } catch (OperationTimeoutException | ProviderSessionTerminationException failed) {
      LOG.atError()
          .addKeyValue("operation", "identity.oidc.register_citizen")
          .addKeyValue("error_code", "KEYCLOAK_UNAVAILABLE")
          .log("citizen registration failed; the account stays disabled and is not retried");
      return false;
    }
  }
}
