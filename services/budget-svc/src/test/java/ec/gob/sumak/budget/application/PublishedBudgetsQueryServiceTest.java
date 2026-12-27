package ec.gob.sumak.budget.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.budget.domain.BudgetAmounts;
import ec.gob.sumak.budget.domain.BudgetLine;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PublishedBudgetsQueryServiceTest {
  private final InMemoryBudget store = new InMemoryBudget();
  private final PublishedBudgetsQueryService query = new PublishedBudgetsQueryService(store);

  private void publishedVersion(int year, Instant at, String codified) {
    var fiscalYear =
        store.years.values().stream()
            .filter(y -> y.year() == year)
            .findFirst()
            .orElseGet(() -> store.year(year));
    var version = store.draftVersion(fiscalYear);
    store.lines.add(
        BudgetLine.of(
            UUID.randomUUID(),
            version.id(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            new BudgetAmounts(
                BigDecimal.ZERO,
                new BigDecimal(codified),
                BigDecimal.ONE,
                BigDecimal.ONE,
                BigDecimal.ZERO)));
    store.versions.put(version.id(), version.publish(at));
  }

  @Test
  void listsPublishedNewestFirstWithTotalsAndSkipsDrafts() {
    publishedVersion(2026, Instant.parse("2026-12-01T00:00:00Z"), "100");
    publishedVersion(2025, Instant.parse("2026-12-02T00:00:00Z"), "50");
    store.draftVersion(store.year(2024));

    var page = query.page(null, 0, null);

    assertThat(page.items()).hasSize(2);
    assertThat(page.items().get(0).year()).isEqualTo(2025);
    assertThat(page.items().get(1).totalCodified()).isEqualByComparingTo("100");
    assertThat(page.items().get(1).lineCount()).isEqualTo(1);
    assertThat(page.nextCursor()).isEmpty();
  }

  @Test
  void pagesWithAnOpaqueCursorAndFiltersByYear() {
    publishedVersion(2026, Instant.parse("2026-12-01T00:00:00Z"), "1");
    publishedVersion(2026, Instant.parse("2026-12-02T00:00:00Z"), "2");

    var first = query.page(null, 1, null);
    var second = query.page(null, 1, first.nextCursor());

    assertThat(first.nextCursor()).isNotEmpty();
    assertThat(second.items()).hasSize(1);
    assertThat(second.items().get(0).totalCodified()).isEqualByComparingTo("1");
    assertThat(second.nextCursor()).isEmpty();
    assertThat(query.page(2030, 10, null).items()).isEmpty();
    assertThat(query.page(2026, 10, null).items()).hasSize(2);
  }

  @Test
  void rejectsBadPageSizeAndCursor() {
    assertThatThrownBy(() -> query.page(null, 51, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> query.page(null, -1, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> query.page(null, 5, "not-a-cursor"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
