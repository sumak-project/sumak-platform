package ec.gob.sumak.engagement.application;

import ec.gob.sumak.engagement.application.port.IdempotencyEntry;
import ec.gob.sumak.engagement.application.port.IdempotencyStore;
import ec.gob.sumak.engagement.application.port.MeetingRepository;
import ec.gob.sumak.engagement.application.port.UnitOfWork;
import ec.gob.sumak.engagement.domain.Meeting;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Command side: creates a meeting in DRAFT. Idempotent by command id: the same id and content
 * returns the same meeting, other content is a conflict. Logs carry identifiers only; titles and
 * texts are never logged.
 */
public final class CreateMeetingService {
  static final String OPERATION = "CreateMeeting";
  private static final String SCOPE = "meeting";
  private static final Logger LOG = LoggerFactory.getLogger(CreateMeetingService.class);

  private final MeetingRepository meetings;
  private final IdempotencyStore idempotency;
  private final UnitOfWork unitOfWork;
  private final Clock clock;

  public CreateMeetingService(
      MeetingRepository meetings,
      IdempotencyStore idempotency,
      UnitOfWork unitOfWork,
      Clock clock) {
    this.meetings = meetings;
    this.idempotency = idempotency;
    this.unitOfWork = unitOfWork;
    this.clock = clock;
  }

  public MeetingReceipt create(CreateMeetingCommand command) {
    var digest = Digests.of(command.content().toString());
    var prior = idempotency.find(SCOPE, OPERATION, command.commandId());
    if (prior.isPresent()) {
      return replay(prior.get(), digest, command.commandId());
    }
    return unitOfWork.execute(() -> store(command, digest));
  }

  private MeetingReceipt store(CreateMeetingCommand command, String digest) {
    var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    var meeting = Meeting.draft(UUID.randomUUID(), command.content(), now);
    var registered =
        idempotency.register(
            new IdempotencyEntry(SCOPE, OPERATION, command.commandId(), digest, meeting.id()));
    if (!registered) {
      var winner =
          idempotency
              .find(SCOPE, OPERATION, command.commandId())
              .orElseThrow(IdempotencyConflictException::new);
      return replay(winner, digest, command.commandId());
    }
    meetings.add(meeting);
    LOG.atInfo()
        .addKeyValue("operation", "create_meeting")
        .log("meeting {} created in DRAFT for command {}", meeting.id(), command.commandId());
    return MeetingReceipt.of(meeting);
  }

  private MeetingReceipt replay(IdempotencyEntry entry, String digest, UUID commandId) {
    if (!entry.requestDigest().equals(digest)) {
      LOG.atWarn()
          .addKeyValue("operation", "create_meeting")
          .addKeyValue("error_code", "IDEMPOTENCY_CONFLICT")
          .log("command {} reused with different content", commandId);
      throw new IdempotencyConflictException();
    }
    var stored =
        meetings.findById(entry.resourceRef()).orElseThrow(IdempotencyConflictException::new);
    LOG.atInfo()
        .addKeyValue("operation", "create_meeting")
        .log("command {} replayed as meeting {}", commandId, stored.id());
    return MeetingReceipt.of(stored);
  }
}
