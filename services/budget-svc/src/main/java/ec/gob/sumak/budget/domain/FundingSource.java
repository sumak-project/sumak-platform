package ec.gob.sumak.budget.domain;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/** A source of income of a fiscal year. */
public record FundingSource(
    UUID id,
    UUID fiscalYearId,
    String code,
    String name,
    FundingKind kind,
    BigDecimal estimatedAmount) {
  public FundingSource {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(fiscalYearId, "fiscalYearId");
    Objects.requireNonNull(kind, "kind");
    code = Text.required(code, "code", 40);
    name = Text.required(name, "name", 200);
    estimatedAmount = BudgetAmounts.normalize(estimatedAmount, "estimatedAmount");
  }

  public static FundingSource of(
      UUID id,
      UUID fiscalYearId,
      String code,
      String name,
      FundingKind kind,
      BigDecimal estimatedAmount) {
    return new FundingSource(id, fiscalYearId, code, name, kind, estimatedAmount);
  }
}
