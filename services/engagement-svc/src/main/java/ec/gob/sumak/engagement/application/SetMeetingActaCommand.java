package ec.gob.sumak.engagement.application;

import ec.gob.sumak.engagement.domain.MeetingActa;
import java.util.Objects;
import java.util.UUID;

/** Replaces the whole acta of a meeting the caller last read at {@code expectedVersion}. */
public record SetMeetingActaCommand(
    UUID commandId, UUID meetingId, long expectedVersion, MeetingActa acta) {
  public SetMeetingActaCommand {
    Objects.requireNonNull(commandId, "commandId");
    Objects.requireNonNull(meetingId, "meetingId");
    Objects.requireNonNull(acta, "acta");
  }
}
