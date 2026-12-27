package ec.gob.sumak.budget.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * The five USD amounts of a budget line, exact to two decimals. Enforces RF-BUDG-09: paid <=
 * accrued <= committed <= codified. Every amount is non-negative and fits {@code numeric(18,2)}.
 */
public record BudgetAmounts(
    BigDecimal initial,
    BigDecimal codified,
    BigDecimal committed,
    BigDecimal accrued,
    BigDecimal paid) {
  private static final BigDecimal LIMIT = new BigDecimal("10000000000000000");

  public BudgetAmounts {
    initial = normalize(initial, "initial");
    codified = normalize(codified, "codified");
    committed = normalize(committed, "committed");
    accrued = normalize(accrued, "accrued");
    paid = normalize(paid, "paid");
    if (paid.compareTo(accrued) > 0
        || accrued.compareTo(committed) > 0
        || committed.compareTo(codified) > 0) {
      throw new BudgetInvariantViolationException();
    }
  }

  /**
   * Amounts with at most two significant decimals; {@code 1.500} is accepted, {@code 1.001} not.
   */
  static BigDecimal normalize(BigDecimal value, String field) {
    Objects.requireNonNull(value, field);
    if (value.signum() < 0 || value.compareTo(LIMIT) >= 0) {
      throw new IllegalArgumentException(field + " is out of range");
    }
    if (value.stripTrailingZeros().scale() > 2) {
      throw new IllegalArgumentException(field + " has more than two decimals");
    }
    return value.setScale(2, RoundingMode.UNNECESSARY);
  }
}
