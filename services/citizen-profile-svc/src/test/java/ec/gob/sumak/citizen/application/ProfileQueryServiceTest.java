package ec.gob.sumak.citizen.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.citizen.application.port.CitizenProfileStore;
import ec.gob.sumak.citizen.application.port.ProfileStoreException;
import ec.gob.sumak.citizen.domain.CitizenProfile;
import ec.gob.sumak.citizen.domain.ProfileStatus;
import ec.gob.sumak.resilience.CircuitBreakerConfig;
import ec.gob.sumak.resilience.Idempotency;
import ec.gob.sumak.resilience.ResiliencePipeline;
import ec.gob.sumak.resilience.RetryConfig;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ProfileQueryServiceTest {
  private final UUID account = UUID.randomUUID();
  private final CitizenProfile profile =
      CitizenProfile.register(
          UUID.randomUUID(),
          account,
          ProfileStatus.PENDING,
          1,
          Instant.parse("2026-12-06T10:00:00Z"));

  private static ResiliencePipeline pipeline(int attempts, int breakerThreshold) {
    return ResiliencePipeline.builder("citizen-profile-read-test", Idempotency.IDEMPOTENT)
        .retry(
            new RetryConfig(
                attempts,
                Duration.ZERO,
                1.0,
                Duration.ZERO,
                failure -> failure instanceof ProfileStoreException))
        .circuitBreaker(
            new CircuitBreakerConfig(
                breakerThreshold,
                Duration.ofMinutes(5),
                1,
                failure -> failure instanceof ProfileStoreException))
        .timeout(Duration.ofSeconds(2))
        .build();
  }

  /** Fails the first {@code failures} reads, then answers with the profile. */
  private final class FlakyStore implements CitizenProfileStore {
    final AtomicInteger calls = new AtomicInteger();
    final int failures;
    final boolean empty;

    FlakyStore(int failures, boolean empty) {
      this.failures = failures;
      this.empty = empty;
    }

    @Override
    public Optional<CitizenProfile> findByAccountRef(UUID accountRef) {
      if (calls.incrementAndGet() <= failures) {
        throw new ProfileStoreException("down", new RuntimeException("sql"));
      }
      return empty ? Optional.empty() : Optional.of(profile);
    }

    @Override
    public Optional<CitizenProfile> lockByAccountRef(UUID accountRef) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void insert(CitizenProfile p) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void update(CitizenProfile next, long expected) {
      throw new UnsupportedOperationException();
    }
  }

  @Test
  void transientStoreFailureIsRetriedBecauseTheReadIsIdempotent() {
    var store = new FlakyStore(2, false);
    var service = new ProfileQueryService(store, pipeline(3, 10));

    assertThat(service.myProfile(account)).isEqualTo(profile);
    assertThat(store.calls).hasValue(3);
  }

  @Test
  void missingProfileIsNotFoundAndIsNeverRetried() {
    var store = new FlakyStore(0, true);
    var service = new ProfileQueryService(store, pipeline(3, 10));

    assertThatThrownBy(() -> service.myProfile(account))
        .isInstanceOf(ProfileNotFoundException.class);
    assertThat(store.calls).hasValue(1);
  }

  @Test
  void exhaustedRetriesBecomeUnavailable() {
    var store = new FlakyStore(99, false);
    var service = new ProfileQueryService(store, pipeline(2, 10));

    assertThatThrownBy(() -> service.myProfile(account))
        .isInstanceOf(ProfileUnavailableException.class);
    assertThat(store.calls).hasValue(2);
  }

  @Test
  void openCircuitFailsFastWithoutTouchingTheStore() {
    var store = new FlakyStore(99, false);
    var service = new ProfileQueryService(store, pipeline(1, 2));
    for (int i = 0; i < 2; i++) {
      assertThatThrownBy(() -> service.myProfile(account))
          .isInstanceOf(ProfileUnavailableException.class);
    }
    int before = store.calls.get();

    assertThatThrownBy(() -> service.myProfile(account))
        .isInstanceOf(ProfileUnavailableException.class);
    assertThat(store.calls).hasValue(before);
  }
}
