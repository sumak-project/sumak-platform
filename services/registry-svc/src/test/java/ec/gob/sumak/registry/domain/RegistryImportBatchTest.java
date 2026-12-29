package ec.gob.sumak.registry.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RegistryImportBatchTest {
  private static final Instant NOW = Instant.parse("2026-12-28T10:00:00Z");

  private static RegistryImportBatch received() {
    return RegistryImportBatch.receive(
        UUID.randomUUID(),
        "SYNTHETIC-SOURCE",
        "batch-001",
        UUID.randomUUID(),
        "a".repeat(64),
        LocalDate.parse("2026-12-01"),
        NOW);
  }

  @Test
  void startsReceivedWithZeroCounts() {
    var batch = received();
    assertThat(batch.status()).isEqualTo(BatchStatus.RECEIVED);
    assertThat(batch.rowCount()).isZero();
    assertThat(batch.acceptedCount()).isZero();
    assertThat(batch.rejectedCount()).isZero();
    assertThat(batch.rowVersion()).isEqualTo(1);
  }

  @Test
  void followsReceivedValidatedActive() {
    var validated = received().validated(10, 8, 2, NOW.plusSeconds(1));
    assertThat(validated.status()).isEqualTo(BatchStatus.VALIDATED);
    assertThat(validated.rowCount()).isEqualTo(10);
    assertThat(validated.acceptedCount()).isEqualTo(8);
    assertThat(validated.rejectedCount()).isEqualTo(2);
    assertThat(validated.rowVersion()).isEqualTo(2);

    var active = validated.activated(NOW.plusSeconds(2));
    assertThat(active.status()).isEqualTo(BatchStatus.ACTIVE);
    assertThat(active.rowVersion()).isEqualTo(3);
    assertThat(active.updatedAt()).isEqualTo(NOW.plusSeconds(2));
  }

  @Test
  void validatedBatchCanBeRejected() {
    var rejected =
        received().validated(5, 0, 5, NOW).rejected("COUNT_MISMATCH", NOW.plusSeconds(1));
    assertThat(rejected.status()).isEqualTo(BatchStatus.REJECTED);
  }

  @Test
  void transitionsAreImmutable() {
    var batch = received();
    batch.validated(1, 1, 0, NOW);
    assertThat(batch.status()).isEqualTo(BatchStatus.RECEIVED);
  }

  @Test
  void rejectsInvalidTransitions() {
    var batch = received();
    assertThatThrownBy(() -> batch.activated(NOW)).isInstanceOf(InvalidTransitionException.class);
    assertThatThrownBy(() -> batch.rejected("COUNT_MISMATCH", NOW))
        .isInstanceOf(InvalidTransitionException.class);

    var validated = batch.validated(1, 1, 0, NOW);
    assertThatThrownBy(() -> validated.validated(1, 1, 0, NOW))
        .isInstanceOf(InvalidTransitionException.class);

    var active = validated.activated(NOW);
    assertThatThrownBy(() -> active.rejected("COUNT_MISMATCH", NOW))
        .isInstanceOf(InvalidTransitionException.class);
    assertThatThrownBy(() -> active.activated(NOW)).isInstanceOf(InvalidTransitionException.class);

    var rejected = validated.rejected("COUNT_MISMATCH", NOW);
    assertThatThrownBy(() -> rejected.activated(NOW))
        .isInstanceOf(InvalidTransitionException.class);
  }

  @Test
  void rejectsInvalidCounts() {
    var batch = received();
    assertThatThrownBy(() -> batch.validated(-1, 0, 0, NOW))
        .isInstanceOf(InvalidRegistryDataException.class);
    assertThatThrownBy(() -> batch.validated(5, -1, 0, NOW))
        .isInstanceOf(InvalidRegistryDataException.class);
    assertThatThrownBy(() -> batch.validated(5, 0, -1, NOW))
        .isInstanceOf(InvalidRegistryDataException.class);
    assertThatThrownBy(() -> batch.validated(5, 3, 3, NOW))
        .isInstanceOf(InvalidRegistryDataException.class);
  }

  @Test
  void rejectsInvalidIdentity() {
    var obj = UUID.randomUUID();
    var date = LocalDate.parse("2026-12-01");
    assertThatThrownBy(
            () ->
                RegistryImportBatch.receive(
                    UUID.randomUUID(), " ", "k", obj, "a".repeat(64), date, NOW))
        .isInstanceOf(InvalidRegistryDataException.class);
    assertThatThrownBy(
            () ->
                RegistryImportBatch.receive(
                    UUID.randomUUID(), "s", "", obj, "a".repeat(64), date, NOW))
        .isInstanceOf(InvalidRegistryDataException.class);
    assertThatThrownBy(
            () -> RegistryImportBatch.receive(UUID.randomUUID(), "s", "k", obj, "abc", date, NOW))
        .isInstanceOf(InvalidRegistryDataException.class);
    assertThatThrownBy(
            () ->
                RegistryImportBatch.receive(
                    UUID.randomUUID(), "s".repeat(81), "k", obj, "a".repeat(64), date, NOW))
        .isInstanceOf(InvalidRegistryDataException.class);
  }

  @Test
  void restoreRejectsInconsistentCounts() {
    assertThatThrownBy(
            () ->
                RegistryImportBatch.restore(
                    UUID.randomUUID(),
                    "s",
                    "k",
                    UUID.randomUUID(),
                    "a".repeat(64),
                    LocalDate.parse("2026-12-01"),
                    2,
                    2,
                    1,
                    BatchStatus.VALIDATED,
                    NOW,
                    NOW,
                    2,
                    null,
                    null,
                    0,
                    null))
        .isInstanceOf(InvalidRegistryDataException.class);
  }
}
