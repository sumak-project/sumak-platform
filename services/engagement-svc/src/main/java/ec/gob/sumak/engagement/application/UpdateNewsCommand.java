package ec.gob.sumak.engagement.application;

import ec.gob.sumak.engagement.domain.NewsContent;
import java.util.Objects;
import java.util.UUID;

/** Replaces the whole content of an article the caller last read at {@code expectedVersion}. */
public record UpdateNewsCommand(
    UUID commandId, UUID newsId, long expectedVersion, NewsContent content) {
  public UpdateNewsCommand {
    Objects.requireNonNull(commandId, "commandId");
    Objects.requireNonNull(newsId, "newsId");
    Objects.requireNonNull(content, "content");
  }
}
