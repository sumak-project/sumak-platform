package ec.gob.sumak.works.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Creation, update and progress rules of a work (SCRUM-437). */
class WorkTrackingTest {
  private static final Instant NOW = Instant.parse("2026-12-31T10:00:00Z");

  static WorkProfile profile(String amount) {
    return new WorkProfile(
        "SYN-CUP-1",
        "Descripcion",
        null,
        null,
        UUID.randomUUID(),
        UUID.randomUUID(),
        null,
        "Tabacundo Centro",
        null,
        "Vialidad",
        null,
        "ROAD",
        2026,
        LocalDate.parse("2026-05-25"),
        LocalDate.parse("2026-08-25"),
        new BigDecimal(amount),
        BigDecimal.ZERO,
        BigDecimal.ZERO,
        "Ing. Juan Perez",
        0,
        false);
  }

  private static Work draft() {
    return Work.create(UUID.randomUUID(), "Obra", null, UUID.randomUUID(), profile("22000.00"));
  }

  @Test
  void createdWorkIsADraftAtVersionOne() {
    var work = draft();
    assertThat(work.status()).isEqualTo(WorkStatus.DRAFT);
    assertThat(work.version()).isEqualTo(1);
    assertThat(work.publishedAt()).isNull();
  }

  @Test
  void remainingAmountIsDerivedFromFinancialProgress() {
    var p = profile("22000.00").withProgress(new BigDecimal("40"), new BigDecimal("60"), 1);
    assertThat(p.remainingAmount()).isEqualByComparingTo("8800.00");
    assertThat(p.termMonths()).isEqualTo(3);
  }

  @Test
  void profileRejectsInvertedDatesAndNegativeAmounts() {
    assertThatThrownBy(
            () ->
                new WorkProfile(
                    "C",
                    "d",
                    null,
                    null,
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    null,
                    "s",
                    null,
                    "c",
                    null,
                    "ROAD",
                    2026,
                    LocalDate.parse("2026-02-01"),
                    LocalDate.parse("2026-01-01"),
                    BigDecimal.ONE,
                    BigDecimal.ZERO,
                    BigDecimal.ZERO,
                    "x",
                    0,
                    false))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> profile("-1")).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void updateBumpsTheVersionAndKeepsPublication() {
    var published = draft().publish(null, NOW);
    var updated = published.update("Nuevo", null, published.parishRef(), profile("30000.00"));
    assertThat(updated.version()).isEqualTo(published.version() + 1);
    assertThat(updated.publicationVersion()).isEqualTo(published.publicationVersion());
    assertThat(updated.title()).isEqualTo("Nuevo");
  }

  @Test
  void progressOnADraftIsRefused() {
    assertThatThrownBy(() -> draft().updateProgress(BigDecimal.TEN, BigDecimal.TEN, 1))
        .isInstanceOf(WorkNotPublishedException.class);
  }

  @Test
  void progressMovesStatusAndRejectsOutOfRangeValues() {
    var published = draft().publish(null, NOW);
    var running = published.updateProgress(new BigDecimal("45"), new BigDecimal("60"), 1);
    assertThat(running.status()).isEqualTo(WorkStatus.IN_PROGRESS);
    assertThat(running.version()).isEqualTo(published.version() + 1);
    var done = running.updateProgress(new BigDecimal("100"), new BigDecimal("100"), 2);
    assertThat(done.status()).isEqualTo(WorkStatus.COMPLETED);
    assertThatThrownBy(() -> running.updateProgress(new BigDecimal("101"), BigDecimal.ONE, 1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> running.updateProgress(BigDecimal.ONE, BigDecimal.ONE, 3))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> running.updateProgress(new BigDecimal("100"), BigDecimal.ONE, 1))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
