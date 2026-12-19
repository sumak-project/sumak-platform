package ec.gob.sumak.works.application;

import ec.gob.sumak.works.application.port.PublishedWorks;
import ec.gob.sumak.works.application.port.PublishedWorks.Position;
import ec.gob.sumak.works.domain.Work;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Keyset-paged list of published works. The cursor is opaque to clients. */
public final class PublishedWorksQueryService {
  private static final Logger LOG = LoggerFactory.getLogger(PublishedWorksQueryService.class);
  static final int DEFAULT_SIZE = 20;
  static final int MAX_SIZE = 50;

  private final PublishedWorks works;

  public PublishedWorksQueryService(PublishedWorks works) {
    this.works = Objects.requireNonNull(works, "works");
  }

  /** {@code nextCursor} is empty on the last page. */
  public record Page(List<Work> items, String nextCursor) {}

  /**
   * @param parishRef optional, may be null
   * @param first page size 1..50; 0 means the default of 20
   * @param after cursor of the previous page, null or empty for the first one
   */
  public Page page(UUID parishRef, int first, String after) {
    int size = first == 0 ? DEFAULT_SIZE : first;
    if (size < 1 || size > MAX_SIZE) {
      throw new IllegalArgumentException("first must be between 1 and 50");
    }
    var position = after == null || after.isEmpty() ? null : decode(after);
    // One extra row tells whether another page exists.
    var rows = works.published(parishRef, position, size + 1);
    var items = rows.size() > size ? rows.subList(0, size) : rows;
    var next = "";
    if (rows.size() > size) {
      var last = items.get(items.size() - 1);
      next = encode(new Position(last.publishedAt(), last.id()));
    }
    LOG.atDebug().addKeyValue("operation", "list_published_works").log("{} items", items.size());
    return new Page(List.copyOf(items), next);
  }

  private static String encode(Position position) {
    var text = position.publishedAt() + "|" + position.workRef();
    return Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(text.getBytes(StandardCharsets.UTF_8));
  }

  private static Position decode(String cursor) {
    try {
      var text = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
      var parts = text.split("\\|", -1);
      if (parts.length != 2) {
        throw new IllegalArgumentException("invalid cursor");
      }
      return new Position(Instant.parse(parts[0]), UUID.fromString(parts[1]));
    } catch (DateTimeParseException invalid) {
      throw new IllegalArgumentException("invalid cursor", invalid);
    }
  }
}
