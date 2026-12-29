package ec.gob.sumak.budget.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PublishedBudgetReadServiceTest {
  private final InMemoryProjection store = new InMemoryProjection();
  private final ProjectBudgetPublishedService projector =
      new ProjectBudgetPublishedService(
          store, Clock.fixed(Instant.parse("2026-12-02T00:00:00Z"), ZoneOffset.UTC));
  private final PublishedBudgetReadService reads = new PublishedBudgetReadService(store);

  private void publish(long version) {
    projector.project(
        new BudgetPublishedFact(
            UUID.randomUUID(),
            Instant.parse("2026-12-01T10:00:00Z"),
            1,
            UUID.randomUUID(),
            2027,
            version,
            Instant.parse("2026-12-01T09:59:00Z"),
            "d" + version));
  }

  @Test
  void listsTheVersionsOfAYearInOrderAndPicksTheLatest() {
    publish(2);
    publish(1);

    assertThat(reads.byYear(2027))
        .extracting(PublishedBudget::publicationVersion)
        .containsExactly(1L, 2L);
    assertThat(reads.latest(2027))
        .get()
        .extracting(PublishedBudget::publicationVersion)
        .isEqualTo(2L);
    assertThat(reads.version(2027, 1)).isPresent();
  }

  @Test
  void anUnpublishedYearIsEmpty() {
    assertThat(reads.byYear(2030)).isEmpty();
    assertThat(reads.latest(2030)).isEmpty();
    assertThat(reads.version(2030, 1)).isEmpty();
  }

  @Test
  void rejectsAnInvalidYearOrVersion() {
    assertThatThrownBy(() -> reads.byYear(1999)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> reads.version(2027, 0)).isInstanceOf(IllegalArgumentException.class);
  }
}
