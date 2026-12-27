package ec.gob.sumak.budget.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class BudgetAmountsTest {

  private static BigDecimal d(String value) {
    return new BigDecimal(value);
  }

  @Test
  void acceptsTheChainPaidAccruedCommittedCodifiedAndNormalizesScale() {
    var amounts = new BudgetAmounts(d("100"), d("100.5"), d("80"), d("60.25"), d("10"));

    assertThat(amounts.codified()).isEqualByComparingTo("100.50");
    assertThat(amounts.codified().scale()).isEqualTo(2);
    assertThat(amounts.initial().scale()).isEqualTo(2);
  }

  @Test
  void acceptsEqualAmountsAtEveryLevel() {
    assertThat(new BudgetAmounts(d("0"), d("5"), d("5"), d("5"), d("5"))).isNotNull();
  }

  @Test
  void rejectsAccruedAboveCommitted() {
    assertThatThrownBy(() -> new BudgetAmounts(d("0"), d("100"), d("50"), d("50.01"), d("0")))
        .isInstanceOf(BudgetInvariantViolationException.class);
  }

  @Test
  void rejectsCommittedAboveCodified() {
    assertThatThrownBy(() -> new BudgetAmounts(d("0"), d("100"), d("100.01"), d("0"), d("0")))
        .isInstanceOf(BudgetInvariantViolationException.class);
  }

  @Test
  void rejectsPaidAboveAccrued() {
    assertThatThrownBy(() -> new BudgetAmounts(d("0"), d("100"), d("100"), d("10"), d("10.01")))
        .isInstanceOf(BudgetInvariantViolationException.class);
  }

  @Test
  void rejectsNegativeMoreThanTwoDecimalsAndTooLargeAmounts() {
    assertThatThrownBy(() -> new BudgetAmounts(d("-1"), d("0"), d("0"), d("0"), d("0")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new BudgetAmounts(d("0"), d("1.001"), d("0"), d("0"), d("0")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> new BudgetAmounts(d("0"), d("10000000000000000"), d("0"), d("0"), d("0")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new BudgetAmounts(null, d("0"), d("0"), d("0"), d("0")))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void trailingZerosBeyondTwoDecimalsAreAccepted() {
    assertThat(new BudgetAmounts(d("1.500"), d("1.500"), d("0"), d("0"), d("0")).initial())
        .isEqualByComparingTo("1.50");
  }
}
