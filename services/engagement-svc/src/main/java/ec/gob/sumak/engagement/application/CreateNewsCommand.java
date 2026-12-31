package ec.gob.sumak.engagement.application;

import ec.gob.sumak.engagement.domain.NewsContent;
import java.util.Objects;
import java.util.UUID;

/** Creates an article in DRAFT. {@code commandId} is the idempotency key. */
public record CreateNewsCommand(UUID commandId, NewsContent content) {
  public CreateNewsCommand {
    Objects.requireNonNull(commandId, "commandId");
    Objects.requireNonNull(content, "content");
  }
}
