package ec.gob.sumak.identity.infrastructure.oidc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.application.CitizenRegistration;
import ec.gob.sumak.identity.application.port.CitizenProvider;
import ec.gob.sumak.identity.application.port.IdentityProviderSessions;
import ec.gob.sumak.identity.application.port.ProviderSessionTerminationException;
import ec.gob.sumak.identity.domain.OidcIdentity;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * SCRUM-355: Decorator over the Keycloak adapter. Termination is idempotent (retry, breaker,
 * timeout); citizen creation is not (breaker and timeout only, never a second POST).
 */
class ResilientKeycloakProviderTest {
  private static final Duration LONG = Duration.ofSeconds(30);

  private final AtomicInteger terminateCalls = new AtomicInteger();
  private final AtomicInteger createCalls = new AtomicInteger();
  private final OidcIdentity identity =
      new OidcIdentity("https://issuer.example/realms/synthetic", "synthetic-subject");
  private final CitizenRegistration registration =
      new CitizenRegistration("cmd", "9999999901", "A", "B", "a@b.test", "synthetic-password");

  private ResilientKeycloakProvider provider(
      IdentityProviderSessions sessions,
      CitizenProvider citizens,
      Duration timeout,
      int threshold) {
    return new ResilientKeycloakProvider(
        sessions,
        citizens,
        new ResilientKeycloakProvider.Settings(
            timeout, 3, timeout, Duration.ofMillis(1), threshold, LONG),
        ResilienceTelemetry.noop());
  }

  @Test
  void retriesTerminationBecauseItIsIdempotent() {
    IdentityProviderSessions flaky =
        subject -> {
          if (terminateCalls.incrementAndGet() < 3) {
            throw new ProviderSessionTerminationException();
          }
        };
    provider(flaky, r -> true, Duration.ofSeconds(2), 10).terminateSessions(identity);
    assertThat(terminateCalls).hasValue(3);
  }

  @Test
  void exhaustedTerminationRetriesFailWithTheDomainError() {
    IdentityProviderSessions down =
        subject -> {
          terminateCalls.incrementAndGet();
          throw new ProviderSessionTerminationException();
        };
    var provider = provider(down, r -> true, Duration.ofSeconds(2), 10);
    assertThatThrownBy(() -> provider.terminateSessions(identity))
        .isInstanceOf(ProviderSessionTerminationException.class);
    assertThat(terminateCalls).hasValue(3);
  }

  @Test
  void terminationTimeoutIsMappedToTheDomainError() {
    IdentityProviderSessions hung =
        subject -> {
          terminateCalls.incrementAndGet();
          try {
            Thread.sleep(5_000);
          } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
          }
        };
    var provider = provider(hung, r -> true, Duration.ofMillis(50), 10);
    assertThatThrownBy(() -> provider.terminateSessions(identity))
        .isInstanceOf(ProviderSessionTerminationException.class);
  }

  @Test
  void circuitOpensAfterConfiguredFailuresAndFailsFast() {
    IdentityProviderSessions down =
        subject -> {
          terminateCalls.incrementAndGet();
          throw new ProviderSessionTerminationException();
        };
    var provider = provider(down, r -> true, Duration.ofSeconds(2), 3);
    assertThatThrownBy(() -> provider.terminateSessions(identity))
        .isInstanceOf(ProviderSessionTerminationException.class);
    int callsWhenOpened = terminateCalls.get();
    assertThat(callsWhenOpened).isEqualTo(3);
    assertThatThrownBy(() -> provider.terminateSessions(identity))
        .isInstanceOf(ProviderSessionTerminationException.class);
    assertThat(terminateCalls).hasValue(callsWhenOpened);
  }

  @Test
  void citizenCreationIsNeverRetried() {
    CitizenProvider failing =
        r -> {
          createCalls.incrementAndGet();
          throw new ProviderSessionTerminationException();
        };
    var provider = provider(s -> {}, failing, Duration.ofSeconds(2), 10);
    assertThat(provider.create(registration)).isFalse();
    assertThat(createCalls).hasValue(1);
  }

  @Test
  void citizenCreationTimeoutAnswersNotRegisteredWithoutRetry() {
    CitizenProvider hung =
        r -> {
          createCalls.incrementAndGet();
          try {
            Thread.sleep(5_000);
          } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
          }
          return true;
        };
    var provider = provider(s -> {}, hung, Duration.ofMillis(50), 10);
    assertThat(provider.create(registration)).isFalse();
    assertThat(createCalls).hasValue(1);
  }

  @Test
  void citizenCreationCircuitOpensAndFailsFast() {
    CitizenProvider failing =
        r -> {
          createCalls.incrementAndGet();
          throw new ProviderSessionTerminationException();
        };
    var provider = provider(s -> {}, failing, Duration.ofSeconds(2), 2);
    provider.create(registration);
    provider.create(registration);
    assertThat(provider.create(registration)).isFalse();
    assertThat(createCalls).hasValue(2);
  }

  @Test
  void aProviderAnswerOfFalseIsNotAnInfrastructureFailure() {
    CitizenProvider rejecting =
        r -> {
          createCalls.incrementAndGet();
          return false;
        };
    var provider = provider(s -> {}, rejecting, Duration.ofSeconds(2), 1);
    provider.create(registration);
    provider.create(registration);
    assertThat(createCalls).hasValue(2);
  }

  @Test
  void successfulCallsPassThrough() {
    assertThat(provider(s -> {}, r -> true, Duration.ofSeconds(2), 3).create(registration))
        .isTrue();
  }
}
