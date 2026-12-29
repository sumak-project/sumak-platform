package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.contracts.budget.v1.CommandResponse;
import ec.gob.sumak.contracts.budget.v1.PublishedBudgetsResponse;
import java.time.Instant;
import java.util.List;

/**
 * Response types of the budget contract, built from budget-svc messages. A value the contract
 * cannot represent fails the field; nothing is truncated or invented.
 */
final class BudgetViews {

  record CommandResult(String resourceRef, int version, int sequence) {}

  record PublishedBudget(
      String budgetVersionRef,
      int year,
      int publicationVersion,
      Instant publishedAt,
      String totalCodified,
      String totalCommitted,
      String totalAccrued,
      int lineCount) {}

  record PublishedBudgetPage(List<PublishedBudget> items, String nextCursor) {}

  private BudgetViews() {}

  static CommandResult result(CommandResponse source) {
    return new CommandResult(
        source.getResourceRef(),
        Wire.version(source.getVersion()),
        Wire.version(source.getSequence()));
  }

  static PublishedBudgetPage page(PublishedBudgetsResponse source) {
    var items =
        source.getItemsList().stream()
            .map(
                item ->
                    new PublishedBudget(
                        item.getBudgetVersionRef(),
                        item.getYear(),
                        Wire.version(item.getPublicationVersion()),
                        // A missing time is not replaced by the epoch; the non-null field fails.
                        item.hasPublishedAt() ? Wire.instant(item.getPublishedAt()) : null,
                        item.getTotalCodified(),
                        item.getTotalCommitted(),
                        item.getTotalAccrued(),
                        Wire.version(item.getLineCount())))
            .toList();
    return new PublishedBudgetPage(
        items, source.getNextCursor().isEmpty() ? null : source.getNextCursor());
  }
}
