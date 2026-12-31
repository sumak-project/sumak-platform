package ec.gob.sumak.engagement.application;

import ec.gob.sumak.engagement.application.port.EventOutbox;
import ec.gob.sumak.engagement.application.port.IdempotencyEntry;
import ec.gob.sumak.engagement.application.port.IdempotencyStore;
import ec.gob.sumak.engagement.application.port.MeetingRepository;
import ec.gob.sumak.engagement.application.port.UnitOfWork;
import ec.gob.sumak.engagement.domain.Meeting;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.function.BiFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Shared mechanics of the commands on an existing meeting: idempotency by command id, the row
 * version guard, and one transaction for the change, its idempotency record and its outbox event.
 * Logs carry identifiers only; titles and texts are never logged.
 */
final class MeetingCommandRunner {
  private static final String SCOPE = "meeting";
  private static final Logger LOG = LoggerFactory.getLogger(MeetingCommandRunner.class);

  private final MeetingRepository meetings;
  private final IdempotencyStore idempotency;
  private final UnitOfWork unitOfWork;
  private final EventOutbox outbox;
  private final Clock clock;

  MeetingCommandRunner(
      MeetingRepository meetings,
      IdempotencyStore idempotency,
      UnitOfWork unitOfWork,
      EventOutbox outbox,
      Clock clock) {
    this.meetings = meetings;
    this.idempotency = idempotency;
    this.unitOfWork = unitOfWork;
    this.outbox = outbox;
    this.clock = clock;
  }

  MeetingReceipt run(
      String operation,
      UUID commandId,
      UUID meetingId,
      long expectedVersion,
      String canonical,
      BiFunction<Meeting, Instant, Meeting> change,
      String eventType) {
    var digest = Digests.of(canonical + "|" + expectedVersion + "|" + meetingId);
    var prior = idempotency.find(SCOPE, operation, commandId);
    if (prior.isPresent()) {
      return replay(operation, prior.get(), digest, commandId);
    }
    return unitOfWork.execute(
        () -> apply(operation, commandId, meetingId, expectedVersion, digest, change, eventType));
  }

  private MeetingReceipt apply(
      String operation,
      UUID commandId,
      UUID meetingId,
      long expectedVersion,
      String digest,
      BiFunction<Meeting, Instant, Meeting> change,
      String eventType) {
    var registered =
        idempotency.register(new IdempotencyEntry(SCOPE, operation, commandId, digest, meetingId));
    if (!registered) {
      var winner =
          idempotency
              .find(SCOPE, operation, commandId)
              .orElseThrow(IdempotencyConflictException::new);
      return replay(operation, winner, digest, commandId);
    }
    var meeting = meetings.findById(meetingId).orElseThrow(MeetingNotFoundException::new);
    if (meeting.rowVersion() != expectedVersion) {
      LOG.atWarn()
          .addKeyValue("operation", logOperation(operation))
          .addKeyValue("error_code", "VERSION_CONFLICT")
          .log("meeting {} is at another version than expected", meetingId);
      throw new VersionConflictException();
    }
    var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    Meeting changed;
    try {
      changed = change.apply(meeting, now);
    } catch (RuntimeException rejected) {
      LOG.atWarn()
          .addKeyValue("operation", logOperation(operation))
          .addKeyValue("error_code", rejected.getClass().getSimpleName())
          .log("command {} rejected for meeting {}", commandId, meetingId);
      throw rejected;
    }
    if (!meetings.update(changed, meeting.rowVersion())) {
      LOG.atWarn()
          .addKeyValue("operation", logOperation(operation))
          .addKeyValue("error_code", "VERSION_CONFLICT")
          .log("meeting {} changed while the command ran", meetingId);
      throw new VersionConflictException();
    }
    outbox.add(
        MeetingChangedEvent.of(
            eventType, UUID.randomUUID(), changed.id(), changed.rowVersion(), now));
    LOG.atInfo()
        .addKeyValue("operation", logOperation(operation))
        .log(
            "meeting {} moved to version {} by command {}",
            changed.id(),
            changed.rowVersion(),
            commandId);
    return MeetingReceipt.of(changed);
  }

  private MeetingReceipt replay(
      String operation, IdempotencyEntry entry, String digest, UUID commandId) {
    if (!entry.requestDigest().equals(digest)) {
      LOG.atWarn()
          .addKeyValue("operation", logOperation(operation))
          .addKeyValue("error_code", "IDEMPOTENCY_CONFLICT")
          .log("command {} reused with different content", commandId);
      throw new IdempotencyConflictException();
    }
    var stored =
        meetings.findById(entry.resourceRef()).orElseThrow(IdempotencyConflictException::new);
    LOG.atInfo()
        .addKeyValue("operation", logOperation(operation))
        .log("command {} replayed as meeting {}", commandId, stored.id());
    return MeetingReceipt.of(stored);
  }

  private static String logOperation(String operation) {
    return operation.replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase(java.util.Locale.ROOT);
  }
}
