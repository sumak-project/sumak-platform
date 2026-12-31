package ec.gob.sumak.engagement.application;

import ec.gob.sumak.engagement.application.port.EventOutbox;
import ec.gob.sumak.engagement.application.port.IdempotencyStore;
import ec.gob.sumak.engagement.application.port.MeetingRepository;
import ec.gob.sumak.engagement.application.port.UnitOfWork;
import java.time.Clock;

/**
 * Command side of an existing meeting: update the content, publish, cancel. Every command is
 * idempotent by command id and guarded by the row version the caller last read; the state change,
 * its idempotency record and its outbox event commit in one transaction (see {@link
 * MeetingCommandRunner}).
 */
public final class ManageMeetingService {
  private final MeetingCommandRunner runner;

  public ManageMeetingService(
      MeetingRepository meetings,
      IdempotencyStore idempotency,
      UnitOfWork unitOfWork,
      EventOutbox outbox,
      Clock clock) {
    this.runner = new MeetingCommandRunner(meetings, idempotency, unitOfWork, outbox, clock);
  }

  public MeetingReceipt update(UpdateMeetingCommand c) {
    return runner.run(
        "UpdateMeeting",
        c.commandId(),
        c.meetingId(),
        c.expectedVersion(),
        c.content().toString(),
        (meeting, now) -> meeting.revise(c.content(), now),
        MeetingChangedEvent.CONTENT_CHANGED);
  }

  public MeetingReceipt publish(MeetingCommand c) {
    return runner.run(
        "PublishMeeting",
        c.commandId(),
        c.meetingId(),
        c.expectedVersion(),
        "publish",
        (meeting, now) -> meeting.publish(now),
        MeetingChangedEvent.PUBLISHED);
  }

  public MeetingReceipt cancel(MeetingCommand c) {
    return runner.run(
        "CancelMeeting",
        c.commandId(),
        c.meetingId(),
        c.expectedVersion(),
        "cancel",
        (meeting, now) -> meeting.cancel(now),
        MeetingChangedEvent.CANCELLED);
  }
}
