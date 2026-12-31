package ec.gob.sumak.engagement.application;

import java.util.Objects;
import java.util.UUID;

/** Publishes a DRAFT article. */
public record PublishNewsCommand(UUID commandId, UUID newsId, long expectedVersion) {
  public PublishNewsCommand {
    Objects.requireNonNull(commandId, "commandId");
    Objects.requireNonNull(newsId, "newsId");
  }
}
