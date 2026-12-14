package ec.gob.sumak.citizen.application;

import ec.gob.sumak.citizen.application.port.CitizenProfileStore;
import ec.gob.sumak.citizen.application.port.ProfileStoreException;
import ec.gob.sumak.citizen.domain.CitizenProfile;
import ec.gob.sumak.resilience.CircuitOpenException;
import ec.gob.sumak.resilience.Policy;
import ec.gob.sumak.resilience.ResilienceException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Read of a profile by account reference. The read is idempotent, so the injected {@link Policy}
 * (composed outside: retry, circuit breaker, per-attempt timeout) may retry it. A missing profile
 * is a business answer, not a failure: it never trips the breaker nor is retried.
 */
public final class ProfileQueryService {
  private static final Logger LOG = LoggerFactory.getLogger(ProfileQueryService.class);
  private static final String OPERATION = "my_profile";

  private final CitizenProfileStore profiles;
  private final Policy readPolicy;

  public ProfileQueryService(CitizenProfileStore profiles, Policy readPolicy) {
    this.profiles = profiles;
    this.readPolicy = readPolicy;
  }

  public CitizenProfile myProfile(UUID accountRef) {
    long started = System.nanoTime();
    LOG.atDebug().addKeyValue("operation", OPERATION).log("Profile read started");
    try {
      // Absence travels as an Optional so only infrastructure failures reach the policy.
      var found = readPolicy.execute(() -> profiles.findByAccountRef(accountRef));
      if (found.isEmpty()) {
        LOG.atWarn()
            .addKeyValue("operation", OPERATION)
            .addKeyValue("error_code", "PROFILE_NOT_FOUND")
            .addKeyValue("duration_ms", millisSince(started))
            .log("Profile not found");
        throw new ProfileNotFoundException();
      }
      LOG.atInfo()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("duration_ms", millisSince(started))
          .log("Profile read completed");
      return found.get();
    } catch (CircuitOpenException open) {
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "CIRCUIT_OPEN")
          .addKeyValue("duration_ms", millisSince(started))
          .log("Profile store circuit is open");
      throw new ProfileUnavailableException(open);
    } catch (ResilienceException | ProfileStoreException exhausted) {
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "STORE_UNAVAILABLE")
          .addKeyValue("duration_ms", millisSince(started))
          .log("Profile store unavailable: {}", exhausted.getClass().getSimpleName());
      throw new ProfileUnavailableException(exhausted);
    }
  }

  private static long millisSince(long startedNanos) {
    return (System.nanoTime() - startedNanos) / 1_000_000;
  }
}
