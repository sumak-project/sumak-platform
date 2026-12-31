package ec.gob.sumak.engagement.domain;

import java.util.Objects;

/** One block of the article body; its position is its index in the content. */
public record NewsBlock(BlockKind kind, LocalizedText text) {
  static final int MAX_TEXT = 4000;

  public NewsBlock {
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(text, "text");
    text.bounded("block text", MAX_TEXT);
  }
}
