package ec.gob.sumak.engagement.application;

import ec.gob.sumak.engagement.domain.MeetingContent;
import java.util.Objects;
import java.util.UUID;

/** Replaces the content of a meeting the caller last read at {@code expectedVersion}. */
public record UpdateMeetingCommand(
    UUID commandId, UUID meetingId, long expectedVersion, MeetingContent content) {
  public UpdateMeetingCommand {
    Objects.requireNonNull(commandId, "commandId");
    Objects.requireNonNull(meetingId, "meetingId");
    Objects.requireNonNull(content, "content");
  }
}
