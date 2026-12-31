package ec.gob.sumak.engagement.domain;

import java.util.Locale;

/** Kind of a body block, with the lowercase name the clients use on the wire. */
public enum BlockKind {
  PARAGRAPH,
  QUOTE,
  HEADING,
  BULLET;

  public String wireName() {
    return name().toLowerCase(Locale.ROOT);
  }

  public static BlockKind parse(String wireName) {
    for (var kind : values()) {
      if (kind.wireName().equals(wireName)) {
        return kind;
      }
    }
    throw new InvalidContentException("unknown block kind");
  }
}
