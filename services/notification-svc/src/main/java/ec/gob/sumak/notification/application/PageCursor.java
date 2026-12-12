package ec.gob.sumak.notification.application;

import ec.gob.sumak.notification.application.port.InboxStore;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

/** Opaque keyset cursor (created_at, id). A malformed cursor is a client error. */
final class PageCursor {
  private PageCursor() {}

  static String encode(InboxStore.Position position) {
    String raw =
        position.createdAt().getEpochSecond()
            + ":"
            + position.createdAt().getNano()
            + ":"
            + position.id();
    return Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(raw.getBytes(StandardCharsets.UTF_8));
  }

  static InboxStore.Position decode(String cursor) {
    try {
      String raw = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
      String[] parts = raw.split(":");
      if (parts.length != 3) {
        throw new IllegalArgumentException("cursor is invalid");
      }
      return new InboxStore.Position(
          Instant.ofEpochSecond(Long.parseLong(parts[0]), Long.parseLong(parts[1])),
          UUID.fromString(parts[2]));
    } catch (IllegalArgumentException | java.time.DateTimeException invalid) {
      throw new IllegalArgumentException("cursor is invalid");
    }
  }
}
