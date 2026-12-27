package ec.gob.sumak.budget.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class BudgetAggregatesTest {
  private static final Instant NOW = Instant.parse("2026-12-27T10:00:00Z");

  @Test
  void aFiscalYearCoversTheCalendarYearInUsdAndStartsOpen() {
    var year = FiscalYear.open(UUID.randomUUID(), 2026);

    assertThat(year.startsOn()).isEqualTo(LocalDate.of(2026, 1, 1));
    assertThat(year.endsOn()).isEqualTo(LocalDate.of(2026, 12, 31));
    assertThat(year.status()).isEqualTo(FiscalYearStatus.DRAFT);
    assertThat(year.version()).isEqualTo(1);
    year.requireOpen();
  }

  @ParameterizedTest
  @ValueSource(ints = {1999, 2101, 0, -2026})
  void aFiscalYearOutsideTheSupportedRangeIsRefused(int year) {
    assertThatThrownBy(() -> FiscalYear.open(UUID.randomUUID(), year))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void closingBumpsTheVersionAndClosedYearsRefuseEveryWrite() {
    var closed = FiscalYear.open(UUID.randomUUID(), 2026).close();

    assertThat(closed.status()).isEqualTo(FiscalYearStatus.CLOSED);
    assertThat(closed.version()).isEqualTo(2);
    assertThatThrownBy(closed::requireOpen).isInstanceOf(FiscalYearClosedException.class);
    assertThatThrownBy(closed::close).isInstanceOf(FiscalYearClosedException.class);
  }

  @Test
  void aBudgetVersionIsPublishedOnlyFromDraft() {
    var draft = BudgetVersion.draft(UUID.randomUUID(), UUID.randomUUID(), 1);

    var published = draft.publish(NOW);

    assertThat(published.status()).isEqualTo(BudgetVersionStatus.PUBLISHED);
    assertThat(published.publishedAt()).isEqualTo(NOW);
    assertThat(published.version()).isEqualTo(draft.version() + 1);
    assertThat(published.number()).isEqualTo(1);
    assertThatThrownBy(() -> published.publish(NOW))
        .isInstanceOf(BudgetVersionNotDraftException.class);
    assertThatThrownBy(published::requireDraft).isInstanceOf(BudgetVersionNotDraftException.class);
    draft.requireDraft();
  }

  @Test
  void aBudgetVersionNumberMustBePositive() {
    assertThatThrownBy(() -> BudgetVersion.draft(UUID.randomUUID(), UUID.randomUUID(), 0))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void fundingSourcesAndProgramsValidateTheirFields() {
    var year = UUID.randomUUID();

    var source =
        FundingSource.of(
            UUID.randomUUID(),
            year,
            "TAX-1",
            "Synthetic tax",
            FundingKind.TAX,
            new BigDecimal("10"));
    assertThat(source.estimatedAmount()).isEqualByComparingTo("10.00");
    assertThatThrownBy(
            () ->
                FundingSource.of(
                    UUID.randomUUID(), year, " ", "n", FundingKind.TAX, BigDecimal.ONE))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                FundingSource.of(
                    UUID.randomUUID(), year, "c", "n", FundingKind.TAX, new BigDecimal("-1")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                FundingSource.of(
                    UUID.randomUUID(), year, "x".repeat(41), "n", FundingKind.TAX, BigDecimal.ONE))
        .isInstanceOf(IllegalArgumentException.class);

    var program = BudgetProgram.of(UUID.randomUUID(), year, "P-1", "Roads", "", null);
    assertThat(program.parishRef()).isNull();
    assertThatThrownBy(() -> BudgetProgram.of(UUID.randomUUID(), year, "P-1", "", "d", null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void aBudgetLineCarriesValidatedAmounts() {
    var amounts =
        new BudgetAmounts(
            BigDecimal.TEN, BigDecimal.TEN, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ZERO);

    var line =
        BudgetLine.of(
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            amounts);

    assertThat(line.amounts()).isEqualTo(amounts);
  }
}
