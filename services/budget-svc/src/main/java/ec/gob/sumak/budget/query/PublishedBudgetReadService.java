package ec.gob.sumak.budget.query;

import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Query side use cases: published budget versions by fiscal year and version. */
public final class PublishedBudgetReadService {
  private static final Logger LOG = LoggerFactory.getLogger(PublishedBudgetReadService.class);

  private final PublishedBudgetReader reader;

  public PublishedBudgetReadService(PublishedBudgetReader reader) {
    this.reader = reader;
  }

  public List<PublishedBudget> byYear(int year) {
    requireYear(year);
    List<PublishedBudget> found = reader.findByYear(year);
    LOG.atDebug()
        .addKeyValue("operation", "read_published_budgets")
        .log("Read {} published version(s) for year {}", found.size(), year);
    return found;
  }

  public Optional<PublishedBudget> latest(int year) {
    List<PublishedBudget> all = byYear(year);
    return all.isEmpty() ? Optional.empty() : Optional.of(all.get(all.size() - 1));
  }

  public Optional<PublishedBudget> version(int year, long publicationVersion) {
    requireYear(year);
    if (publicationVersion < 1) {
      throw new IllegalArgumentException("publication version starts at 1");
    }
    return reader.find(year, publicationVersion);
  }

  private static void requireYear(int year) {
    if (year < BudgetPublishedFact.MIN_YEAR || year > BudgetPublishedFact.MAX_YEAR) {
      throw new IllegalArgumentException("year out of range");
    }
  }
}
