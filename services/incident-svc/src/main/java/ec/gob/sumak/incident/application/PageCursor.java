package ec.gob.sumak.incident.application;

import ec.gob.sumak.incident.application.port.IncidentStore.Position;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

/** Opaque keyset cursor. It only narrows the owner's own rows. */
final class PageCursor {
  private static final int MAX_LENGTH = 200;

  private PageCursor() {}

  static String encode(Position position) {
    var text = position.createdAt() + "|" + position.id();
    return Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(text.getBytes(StandardCharsets.UTF_8));
  }

  static Position decode(String cursor) {
    if (cursor == null || cursor.isEmpty()) {
      return null;
    }
    if (cursor.length() > MAX_LENGTH) {
      throw new IllegalArgumentException("invalid cursor");
    }
    var text = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
    int separator = text.indexOf('|');
    if (separator < 0) {
      throw new IllegalArgumentException("invalid cursor");
    }
    try {
      return new Position(
          Instant.parse(text.substring(0, separator)),
          UUID.fromString(text.substring(separator + 1)));
    } catch (DateTimeException invalid) {
      throw new IllegalArgumentException("invalid cursor", invalid);
    }
  }
}
