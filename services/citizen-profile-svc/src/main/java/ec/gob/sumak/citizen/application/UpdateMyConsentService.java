package ec.gob.sumak.citizen.application;

import ec.gob.sumak.citizen.application.port.CitizenProfileStore;
import ec.gob.sumak.citizen.application.port.ConsentStore;
import ec.gob.sumak.citizen.application.port.IdempotencyStore;
import ec.gob.sumak.citizen.application.port.StaleProfileException;
import ec.gob.sumak.citizen.application.port.UnitOfWork;
import ec.gob.sumak.citizen.domain.ConsentDecision;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Holder consent decision. One local transaction: lock the profile row, answer a replay of the same
 * command, append the decision to the history when it differs from the latest one, advance the
 * profile version, append {@code ConsentChanged} (references and purpose code only) and record the
 * idempotency entry. A write is never retried by a resilience policy; the caller retries with the
 * same commandId. A revocation is always accepted, even for a suspended profile. Logs carry
 * operation, outcome and duration only: never the account reference, purpose or decision.
 */
public final class UpdateMyConsentService implements UpdateMyConsentUseCase {
  private static final Logger LOG = LoggerFactory.getLogger(UpdateMyConsentService.class);
  private static final String OPERATION = "update_my_consent";

  private final UnitOfWork unitOfWork;
  private final CitizenProfileStore profiles;
  private final ConsentStore consents;
  private final IdempotencyStore idempotency;
  private final ProfileEventRecorder events;
  private final Clock clock;
  private final Supplier<UUID> ids;

  public UpdateMyConsentService(
      UnitOfWork unitOfWork,
      CitizenProfileStore profiles,
      ConsentStore consents,
      IdempotencyStore idempotency,
      ProfileEventRecorder events,
      Clock clock) {
    this(unitOfWork, profiles, consents, idempotency, events, clock, UUID::randomUUID);
  }

  public UpdateMyConsentService(
      UnitOfWork unitOfWork,
      CitizenProfileStore profiles,
      ConsentStore consents,
      IdempotencyStore idempotency,
      ProfileEventRecorder events,
      Clock clock,
      Supplier<UUID> ids) {
    this.unitOfWork = unitOfWork;
    this.profiles = profiles;
    this.consents = consents;
    this.idempotency = idempotency;
    this.events = events;
    this.clock = clock;
    this.ids = ids;
  }

  @Override
  public Result update(Command command) {
    long started = System.nanoTime();
    LOG.atDebug().addKeyValue("operation", OPERATION).log("Consent update started");
    try {
      Result result = unitOfWork.inTransaction(() -> apply(command));
      LOG.atInfo()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("duration_ms", millisSince(started))
          .log("Consent update completed changed={}", result.changed());
      return result;
    } catch (ProfileNotFoundException
        | IdempotencyConflictException
        | StaleProfileException
        | IllegalArgumentException rejected) {
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", rejected.getClass().getSimpleName())
          .addKeyValue("duration_ms", millisSince(started))
          .log("Consent update rejected");
      throw rejected;
    } catch (RuntimeException failure) {
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "UPDATE_FAILED")
          .addKeyValue("duration_ms", millisSince(started))
          .log("Consent update failed: {}", failure.getClass().getName());
      throw failure;
    }
  }

  private Result apply(Command command) {
    // The row lock serializes concurrent calls of the same citizen, so "latest" cannot race.
    var profile =
        profiles.lockByAccountRef(command.accountRef()).orElseThrow(ProfileNotFoundException::new);
    String digest = digest(command);
    var replay = idempotency.find(command.commandId(), command.accountRef(), OPERATION);
    if (replay.isPresent()) {
      if (!replay.get().requestDigest().equals(digest)) {
        throw new IdempotencyConflictException();
      }
      LOG.atInfo().addKeyValue("operation", OPERATION).log("Consent update replayed");
      return new Result(
          replay.get().resourceRef(), replay.get().resultVersion(), replay.get().changed());
    }
    var now = clock.instant();
    var decision =
        new ConsentDecision(
            ids.get(),
            profile.id(),
            command.purpose(),
            command.policyVersion(),
            command.granted(),
            now,
            command.channel());
    var latest = consents.latest(profile.id(), command.purpose());
    if (latest.isPresent()
        && latest.get().sameOutcomeAs(decision.policyVersion(), decision.granted())) {
      idempotency.register(
          command.commandId(),
          command.accountRef(),
          OPERATION,
          digest,
          latest.get().id(),
          profile.rowVersion(),
          false);
      return new Result(latest.get().id(), profile.rowVersion(), false);
    }
    consents.append(decision);
    var next = profile.advanced(now);
    profiles.update(next, profile.rowVersion());
    events.consentChanged(
        profile.accountRef(),
        decision.purpose(),
        decision.granted(),
        decision.id(),
        next.rowVersion());
    idempotency.register(
        command.commandId(),
        command.accountRef(),
        OPERATION,
        digest,
        decision.id(),
        next.rowVersion(),
        true);
    return new Result(decision.id(), next.rowVersion(), true);
  }

  private static String digest(Command command) {
    String canonical =
        command.accountRef()
            + "|"
            + command.purpose()
            + "|"
            + command.granted()
            + "|"
            + command.policyVersion()
            + "|"
            + command.channel();
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256")
                  .digest(canonical.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 unavailable", impossible);
    }
  }

  private static long millisSince(long startedNanos) {
    return (System.nanoTime() - startedNanos) / 1_000_000;
  }
}
