package ec.gob.sumak.engagement.application;

import java.util.Objects;
import java.util.UUID;

/** Archives a DRAFT or PUBLISHED article. */
public record ArchiveNewsCommand(UUID commandId, UUID newsId, long expectedVersion) {
  public ArchiveNewsCommand {
    Objects.requireNonNull(commandId, "commandId");
    Objects.requireNonNull(newsId, "newsId");
  }
}
