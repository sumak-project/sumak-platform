package ec.gob.sumak.engagement.application;

import java.util.Objects;
import java.util.UUID;

/** A state command (publish, cancel, publish acta) on a meeting read at {@code expectedVersion}. */
public record MeetingCommand(UUID commandId, UUID meetingId, long expectedVersion) {
  public MeetingCommand {
    Objects.requireNonNull(commandId, "commandId");
    Objects.requireNonNull(meetingId, "meetingId");
  }
}
