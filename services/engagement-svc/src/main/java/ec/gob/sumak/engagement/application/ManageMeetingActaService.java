package ec.gob.sumak.engagement.application;

import ec.gob.sumak.engagement.application.port.EventOutbox;
import ec.gob.sumak.engagement.application.port.IdempotencyStore;
import ec.gob.sumak.engagement.application.port.MeetingRepository;
import ec.gob.sumak.engagement.application.port.UnitOfWork;
import java.time.Clock;

/**
 * Command side of the minutes of a meeting: set the acta and publish it to citizens. Same
 * guarantees as {@link ManageMeetingService}: idempotent by command id, guarded by the row version,
 * one transaction with its outbox event.
 */
public final class ManageMeetingActaService {
  private final MeetingCommandRunner runner;

  public ManageMeetingActaService(
      MeetingRepository meetings,
      IdempotencyStore idempotency,
      UnitOfWork unitOfWork,
      EventOutbox outbox,
      Clock clock) {
    this.runner = new MeetingCommandRunner(meetings, idempotency, unitOfWork, outbox, clock);
  }

  public MeetingReceipt setActa(SetMeetingActaCommand c) {
    return runner.run(
        "SetMeetingActa",
        c.commandId(),
        c.meetingId(),
        c.expectedVersion(),
        c.acta().toString(),
        (meeting, now) -> meeting.withActa(c.acta(), now),
        MeetingChangedEvent.ACTA_CHANGED);
  }

  public MeetingReceipt publishActa(MeetingCommand c) {
    return runner.run(
        "PublishMeetingActa",
        c.commandId(),
        c.meetingId(),
        c.expectedVersion(),
        "publish-acta",
        (meeting, now) -> meeting.publishActa(now),
        MeetingChangedEvent.ACTA_PUBLISHED);
  }
}
