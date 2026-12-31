package ec.gob.sumak.engagement.application;

import ec.gob.sumak.engagement.domain.MeetingContent;
import java.util.Objects;
import java.util.UUID;

/** Creates a meeting in DRAFT. {@code commandId} is the idempotency key. */
public record CreateMeetingCommand(UUID commandId, MeetingContent content) {
  public CreateMeetingCommand {
    Objects.requireNonNull(commandId, "commandId");
    Objects.requireNonNull(content, "content");
  }
}
