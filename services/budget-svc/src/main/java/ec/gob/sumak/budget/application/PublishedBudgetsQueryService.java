package ec.gob.sumak.budget.application;

import ec.gob.sumak.budget.application.port.PublishedBudget;
import ec.gob.sumak.budget.application.port.PublishedBudgets;
import ec.gob.sumak.budget.application.port.PublishedBudgets.Position;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Keyset-paged list of published budget versions. The cursor is opaque to clients. */
public final class PublishedBudgetsQueryService {
  private static final Logger LOG = LoggerFactory.getLogger(PublishedBudgetsQueryService.class);
  static final int DEFAULT_SIZE = 20;
  static final int MAX_SIZE = 50;

  private final PublishedBudgets budgets;

  public PublishedBudgetsQueryService(PublishedBudgets budgets) {
    this.budgets = Objects.requireNonNull(budgets, "budgets");
  }

  /** {@code nextCursor} is empty on the last page. */
  public record Page(List<PublishedBudget> items, String nextCursor) {}

  /**
   * @param year optional fiscal year, may be null; 0 also means all years
   * @param first page size 1..50; 0 means the default of 20
   * @param after cursor of the previous page, null or empty for the first one
   */
  public Page page(Integer year, int first, String after) {
    int size = first == 0 ? DEFAULT_SIZE : first;
    if (size < 1 || size > MAX_SIZE) {
      throw new IllegalArgumentException("first must be between 1 and 50");
    }
    var position = after == null || after.isEmpty() ? null : decode(after);
    // One extra row tells whether another page exists.
    var rows = budgets.published(year == null || year == 0 ? null : year, position, size + 1);
    var items = rows.size() > size ? rows.subList(0, size) : rows;
    var next = "";
    if (rows.size() > size) {
      var last = items.get(items.size() - 1);
      next = encode(new Position(last.publishedAt(), last.budgetVersionRef()));
    }
    LOG.atDebug().addKeyValue("operation", "list_published_budgets").log("{} items", items.size());
    return new Page(List.copyOf(items), next);
  }

  private static String encode(Position position) {
    var text = position.publishedAt() + "|" + position.budgetVersionRef();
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
    } catch (DateTimeParseException | IllegalArgumentException invalid) {
      throw new IllegalArgumentException("invalid cursor", invalid);
    }
  }
}
