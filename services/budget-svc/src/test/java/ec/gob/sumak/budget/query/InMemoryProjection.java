package ec.gob.sumak.budget.query;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Test double with the semantics the ports promise: inbox dedupe, digest check, monotonic version.
 */
final class InMemoryProjection implements ProjectionStore, PublishedBudgetReader {
  private final Map<UUID, String> inbox = new HashMap<>();
  private final Map<String, PublishedBudget> items = new HashMap<>();
  private RuntimeException failure;

  void failWith(RuntimeException failure) {
    this.failure = failure;
  }

  @Override
  public ApplyOutcome apply(BudgetPublishedFact fact, Instant projectedAt) {
    if (failure != null) {
      throw failure;
    }
    String seen = inbox.get(fact.eventId());
    if (seen != null) {
      if (!seen.equals(fact.digest())) {
        throw new EventIntegrityException("same event id with another digest");
      }
      return ApplyOutcome.DUPLICATE;
    }
    inbox.put(fact.eventId(), fact.digest());
    String key = fact.year() + "#" + fact.publicationVersion();
    PublishedBudget current = items.get(key);
    if (current != null && current.sourceVersion() >= fact.aggregateVersion()) {
      return ApplyOutcome.STALE;
    }
    items.put(key, PublishedBudget.from(fact, projectedAt));
    return ApplyOutcome.APPLIED;
  }

  @Override
  public List<PublishedBudget> findByYear(int year) {
    return items.values().stream()
        .filter(item -> item.year() == year)
        .sorted(Comparator.comparingLong(PublishedBudget::publicationVersion))
        .toList();
  }

  @Override
  public Optional<PublishedBudget> find(int year, long publicationVersion) {
    return Optional.ofNullable(items.get(year + "#" + publicationVersion));
  }

  int size() {
    return new ArrayList<>(items.values()).size();
  }
}
