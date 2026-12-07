package ec.gob.sumak.citizen.application;

import ec.gob.sumak.citizen.application.port.CitizenProfileStore;
import ec.gob.sumak.citizen.application.port.IdempotencyStore;
import ec.gob.sumak.citizen.application.port.StaleProfileException;
import ec.gob.sumak.citizen.application.port.UnitOfWork;
import ec.gob.sumak.citizen.domain.CitizenProfile;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Holder edit of the non-sensitive profile fields. One local transaction: lock the profile row,
 * answer a replay of the same command, refuse a stale {@code expectedVersion}, change the profile,
 * append {@code CitizenProfileUpdated} (field codes only) and record the idempotency entry. It is a
 * write, so it is never retried by a resilience policy; the caller retries with the same commandId
 * and gets the stored result. Logs carry operation, outcome and duration only: never the account
 * reference, parish or any field value.
 */
public final class UpdateMyProfileService implements UpdateMyProfileUseCase {
  private static final Logger LOG = LoggerFactory.getLogger(UpdateMyProfileService.class);
  private static final String OPERATION = "update_my_profile";

  private final UnitOfWork unitOfWork;
  private final CitizenProfileStore profiles;
  private final IdempotencyStore idempotency;
  private final ProfileEventRecorder events;
  private final Clock clock;

  public UpdateMyProfileService(
      UnitOfWork unitOfWork,
      CitizenProfileStore profiles,
      IdempotencyStore idempotency,
      ProfileEventRecorder events,
      Clock clock) {
    this.unitOfWork = unitOfWork;
    this.profiles = profiles;
    this.idempotency = idempotency;
    this.events = events;
    this.clock = clock;
  }

  @Override
  public Result update(Command command) {
    long started = System.nanoTime();
    LOG.atDebug().addKeyValue("operation", OPERATION).log("Profile update started");
    try {
      Result result = unitOfWork.inTransaction(() -> apply(command));
      LOG.atInfo()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("duration_ms", millisSince(started))
          .log("Profile update completed changed={}", result.changed());
      return result;
    } catch (ProfileNotFoundException
        | ProfileSuspendedException
        | IdempotencyConflictException
        | StaleProfileException
        | IllegalArgumentException rejected) {
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", rejected.getClass().getSimpleName())
          .addKeyValue("duration_ms", millisSince(started))
          .log("Profile update rejected");
      throw rejected;
    } catch (RuntimeException failure) {
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "UPDATE_FAILED")
          .addKeyValue("duration_ms", millisSince(started))
          .log("Profile update failed: {}", failure.getClass().getName());
      throw failure;
    }
  }

  private Result apply(Command command) {
    // The row lock serializes concurrent calls with the same commandId.
    var profile =
        profiles.lockByAccountRef(command.accountRef()).orElseThrow(ProfileNotFoundException::new);
    String digest = digest(command);
    var replay = idempotency.find(command.commandId(), command.accountRef(), OPERATION);
    if (replay.isPresent()) {
      if (!replay.get().requestDigest().equals(digest)) {
        throw new IdempotencyConflictException();
      }
      LOG.atInfo().addKeyValue("operation", OPERATION).log("Profile update replayed");
      return new Result(replay.get().resultVersion(), replay.get().changed());
    }
    if (profile.rowVersion() != command.expectedVersion()) {
      throw new StaleProfileException();
    }
    final CitizenProfile.DetailsChange change;
    try {
      change = profile.changeDetails(command.parishRef(), command.language(), clock.instant());
    } catch (IllegalStateException suspended) {
      throw new ProfileSuspendedException();
    }
    if (change.changed()) {
      profiles.update(change.profile(), profile.rowVersion());
      events.updated(
          profile.accountRef(), change.changedFieldCodes(), change.profile().rowVersion());
    }
    long version = change.profile().rowVersion();
    idempotency.register(
        command.commandId(),
        command.accountRef(),
        OPERATION,
        digest,
        profile.id(),
        version,
        change.changed());
    return new Result(version, change.changed());
  }

  private static String digest(Command command) {
    String canonical =
        command.accountRef()
            + "|"
            + command.expectedVersion()
            + "|"
            + command.parishRef()
            + "|"
            + command.language();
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
