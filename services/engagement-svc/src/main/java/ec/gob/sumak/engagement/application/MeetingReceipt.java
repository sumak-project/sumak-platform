package ec.gob.sumak.engagement.application;

import ec.gob.sumak.engagement.domain.Meeting;
import ec.gob.sumak.engagement.domain.MeetingStatus;
import java.util.UUID;

/** Outcome of a meeting command. */
public record MeetingReceipt(UUID meetingId, MeetingStatus status, long rowVersion) {
  static MeetingReceipt of(Meeting meeting) {
    return new MeetingReceipt(meeting.id(), meeting.status(), meeting.rowVersion());
  }
}
