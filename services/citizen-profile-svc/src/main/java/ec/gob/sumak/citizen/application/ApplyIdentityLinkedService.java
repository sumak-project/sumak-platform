package ec.gob.sumak.citizen.application;

import ec.gob.sumak.citizen.application.port.CitizenProfileStore;
import ec.gob.sumak.citizen.application.port.ProcessedEventStore;
import ec.gob.sumak.citizen.application.port.StaleProfileException;
import ec.gob.sumak.citizen.application.port.UnitOfWork;
import ec.gob.sumak.citizen.domain.CitizenProfile;
import ec.gob.sumak.citizen.domain.ProfileStatus;
import java.time.Clock;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Idempotent consumer of IdentityLinked. Inbox row and profile effect commit in one transaction; a
 * duplicate (same eventId and digest) has no second effect; the same eventId with another digest is
 * an integrity error; a status change records one CitizenProfileUpdated outbox row in the same
 * transaction; a version gap records nothing so the watermark never advances silently. Logs carry
 * event ids and outcomes only: never the account reference, token or cedula.
 */
public final class ApplyIdentityLinkedService implements IdentityLinkedUseCase {
  private static final Logger LOG = LoggerFactory.getLogger(ApplyIdentityLinkedService.class);
  private static final String OPERATION = "apply_identity_linked";

  private final UnitOfWork unitOfWork;
  private final ProcessedEventStore inbox;
  private final CitizenProfileStore profiles;
  private final Clock clock;
  private final ProfileEventRecorder events;

  public ApplyIdentityLinkedService(
      UnitOfWork unitOfWork,
      ProcessedEventStore inbox,
      CitizenProfileStore profiles,
      Clock clock,
      ProfileEventRecorder events) {
    this.unitOfWork = unitOfWork;
    this.inbox = inbox;
    this.profiles = profiles;
    this.clock = clock;
    this.events = events;
  }

  @Override
  public ApplyOutcome apply(IdentityLinkedEvent event) {
    long started = System.nanoTime();
    LOG.atInfo()
        .addKeyValue("operation", OPERATION)
        .log("IdentityLinked received event_id={}", event.eventId());
    try {
      ApplyOutcome outcome = attempt(event);
      log(outcome, event, started);
      return outcome;
    } catch (VersionGap gap) {
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "VERSION_GAP")
          .addKeyValue("duration_ms", millisSince(started))
          .log(
              "IdentityLinked version gap event_id={} expected={} received={}; watermark unchanged,"
                  + " reconcile from an authorized snapshot",
              event.eventId(),
              gap.expected,
              event.aggregateVersion());
      return ApplyOutcome.VERSION_GAP;
    } catch (EventIntegrityException integrity) {
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "EVENT_INTEGRITY")
          .addKeyValue("duration_ms", millisSince(started))
          .log(
              "IdentityLinked rejected: event_id={} reused with different content",
              event.eventId());
      throw integrity;
    }
  }

  /**
   * One re-read is enough: the loser of a concurrent insert (same event or first events of one
   * account) then sees the winner's rows.
   */
  private ApplyOutcome attempt(IdentityLinkedEvent event) {
    try {
      return unitOfWork.inTransaction(() -> applyInTransaction(event));
    } catch (EventRaceLost | StaleProfileException raced) {
      LOG.atDebug()
          .addKeyValue("operation", OPERATION)
          .log("Concurrent delivery detected event_id={}; re-reading", event.eventId());
      return unitOfWork.inTransaction(() -> applyInTransaction(event));
    }
  }

  private ApplyOutcome applyInTransaction(IdentityLinkedEvent event) {
    var known = inbox.digestOf(event.eventId());
    if (known.isPresent()) {
      return duplicateOrIntegrity(event, known.get());
    }
    // Lock before the inbox insert so two events of one account serialize.
    var current = profiles.lockByAccountRef(event.accountRef());
    ApplyOutcome outcome;
    if (!IdentityLinkedEvent.CHANNEL_CITIZEN.equals(event.channel())) {
      outcome = ApplyOutcome.IGNORED_CHANNEL;
    } else {
      ProfileStatus status = ProfileStatus.fromContract(event.status());
      long expected = current.map(CitizenProfile::expectedNextIdentityVersion).orElse(1L);
      if (event.aggregateVersion() != expected) {
        throw new VersionGap(expected);
      }
      var now = clock.instant();
      if (current.isEmpty()) {
        profiles.insert(
            CitizenProfile.register(
                UUID.randomUUID(), event.accountRef(), status, event.aggregateVersion(), now));
      } else {
        var profile = current.get();
        var next = profile.applyIdentityVersion(status, event.aggregateVersion(), now);
        profiles.update(next, profile.rowVersion());
        if (next.status() != profile.status()) {
          // Same transaction as the update: the event row commits or rolls back with it. A new
          // profile and a watermark-only change record no event (the profile is not complete).
          events.updated(next.id(), java.util.List.of("status"), next.rowVersion());
        }
      }
      outcome = ApplyOutcome.APPLIED;
    }
    if (!inbox.register(
        event.eventId(),
        IdentityLinkedEvent.EVENT_TYPE,
        event.digest(),
        event.accountRef(),
        event.aggregateVersion())) {
      // A concurrent delivery of the same event won the insert: roll back this effect.
      throw new EventRaceLost();
    }
    return outcome;
  }

  private ApplyOutcome duplicateOrIntegrity(IdentityLinkedEvent event, String knownDigest) {
    if (!knownDigest.equals(event.digest())) {
      throw new EventIntegrityException();
    }
    return ApplyOutcome.DUPLICATE;
  }

  private void log(ApplyOutcome outcome, IdentityLinkedEvent event, long started) {
    LOG.atInfo()
        .addKeyValue("operation", OPERATION)
        .addKeyValue("duration_ms", millisSince(started))
        .log("IdentityLinked {} event_id={}", outcome, event.eventId());
    LOG.atDebug()
        .addKeyValue("operation", OPERATION)
        .log("IdentityLinked aggregate_version={}", event.aggregateVersion());
  }

  private static long millisSince(long startedNanos) {
    return (System.nanoTime() - startedNanos) / 1_000_000;
  }

  /** Internal control flow: thrown inside the transaction so the whole attempt rolls back. */
  private static final class VersionGap extends RuntimeException {
    private final transient long expected;

    VersionGap(long expected) {
      super(null, null, false, false);
      this.expected = expected;
    }
  }

  /** A concurrent delivery recorded the event first; the caller redelivers and sees a duplicate. */
  private static final class EventRaceLost extends RuntimeException {
    EventRaceLost() {
      super("concurrent delivery of the same event", null, false, false);
    }
  }
}
