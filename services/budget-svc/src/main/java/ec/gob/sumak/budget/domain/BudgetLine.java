package ec.gob.sumak.budget.domain;

import java.util.Objects;
import java.util.UUID;

/** The authoritative financial line of a budget version. */
public record BudgetLine(
    UUID id,
    UUID budgetVersionId,
    UUID programId,
    UUID classifierItemId,
    UUID fundingSourceId,
    BudgetAmounts amounts) {
  public BudgetLine {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(budgetVersionId, "budgetVersionId");
    Objects.requireNonNull(programId, "programId");
    Objects.requireNonNull(classifierItemId, "classifierItemId");
    Objects.requireNonNull(fundingSourceId, "fundingSourceId");
    Objects.requireNonNull(amounts, "amounts");
  }

  public static BudgetLine of(
      UUID id,
      UUID budgetVersionId,
      UUID programId,
      UUID classifierItemId,
      UUID fundingSourceId,
      BudgetAmounts amounts) {
    return new BudgetLine(
        id, budgetVersionId, programId, classifierItemId, fundingSourceId, amounts);
  }
}
