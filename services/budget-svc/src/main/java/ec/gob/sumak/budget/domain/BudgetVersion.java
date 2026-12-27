package ec.gob.sumak.budget.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A numbered budget version of a fiscal year. {@code publishedAt} is null until published; {@code
 * version} is the optimistic row version.
 */
public record BudgetVersion(
    UUID id,
    UUID fiscalYearId,
    int number,
    BudgetVersionStatus status,
    Instant publishedAt,
    long version) {
  public BudgetVersion {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(fiscalYearId, "fiscalYearId");
    Objects.requireNonNull(status, "status");
    if (number < 1) {
      throw new IllegalArgumentException("number must be positive");
    }
  }

  public static BudgetVersion draft(UUID id, UUID fiscalYearId, int number) {
    return new BudgetVersion(id, fiscalYearId, number, BudgetVersionStatus.DRAFT, null, 1);
  }

  public void requireDraft() {
    if (status != BudgetVersionStatus.DRAFT) {
      throw new BudgetVersionNotDraftException();
    }
  }

  public BudgetVersion publish(Instant now) {
    requireDraft();
    return new BudgetVersion(
        id,
        fiscalYearId,
        number,
        BudgetVersionStatus.PUBLISHED,
        Objects.requireNonNull(now, "now"),
        version + 1);
  }
}
