package ec.gob.sumak.engagement.domain;

import java.util.Objects;

/** One block of the minutes text; its position is its index in the acta. */
public record ActaBlock(BlockKind kind, LocalizedText text) {
  static final int MAX_TEXT = 4000;

  public ActaBlock {
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(text, "text").bounded("acta text", MAX_TEXT);
  }
}
