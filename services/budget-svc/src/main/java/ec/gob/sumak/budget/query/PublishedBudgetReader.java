package ec.gob.sumak.budget.query;

import java.util.List;
import java.util.Optional;

/** Read port of the read model. It never touches the write database. */
public interface PublishedBudgetReader {
  /** Versions of a fiscal year, ascending by publication version. */
  List<PublishedBudget> findByYear(int year);

  Optional<PublishedBudget> find(int year, long publicationVersion);
}
