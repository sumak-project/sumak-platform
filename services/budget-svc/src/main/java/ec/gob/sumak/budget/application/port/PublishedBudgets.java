package ec.gob.sumak.budget.application.port;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface PublishedBudgets {
  /** The last item of the previous page. */
  record Position(Instant publishedAt, UUID budgetVersionRef) {}

  /**
   * Published versions, newest first, strictly after {@code after}. {@code year} and {@code after}
   * may be null.
   */
  List<PublishedBudget> published(Integer year, Position after, int limit);
}
