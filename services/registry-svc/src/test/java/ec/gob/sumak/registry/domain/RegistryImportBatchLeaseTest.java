package ec.gob.sumak.registry.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Lease/claim and validation-result behavior of the import batch (SCRUM-383, synthetic data). */
class RegistryImportBatchLeaseTest {
  private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");
  private static final Duration LEASE = Duration.ofMinutes(5);

  private static RegistryImportBatch received() {
    return RegistryImportBatch.receive(
        UUID.randomUUID(),
        "SYNTHETIC-SOURCE",
        "batch-lease",
        UUID.randomUUID(),
        "a".repeat(64),
        LocalDate.parse("2026-12-01"),
        NOW);
  }

  @Test
  void newBatchHasNoLeaseAndNoAttempts() {
    var batch = received();
    assertThat(batch.claimedBy()).isEmpty();
    assertThat(batch.leaseUntil()).isEmpty();
    assertThat(batch.attempts()).isZero();
    assertThat(batch.rejectReason()).isEmpty();
  }

  @Test
  void claimSetsWorkerLeaseAttemptAndVersion() {
    var claimed = received().claim("worker-1", NOW, LEASE);
    assertThat(claimed.status()).isEqualTo(BatchStatus.RECEIVED);
    assertThat(claimed.claimedBy()).contains("worker-1");
    assertThat(claimed.leaseUntil()).contains(NOW.plus(LEASE));
    assertThat(claimed.attempts()).isEqualTo(1);
    assertThat(claimed.rowVersion()).isEqualTo(2);
    assertThat(claimed.updatedAt()).isEqualTo(NOW);
  }

  @Test
  void claimIsRefusedWhileLeaseIsActive() {
    var claimed = received().claim("worker-1", NOW, LEASE);
    assertThatThrownBy(() -> claimed.claim("worker-2", NOW.plusSeconds(299), LEASE))
        .isInstanceOf(LeaseHeldException.class);
    assertThatThrownBy(() -> claimed.claim("worker-1", NOW.plusSeconds(1), LEASE))
        .isInstanceOf(LeaseHeldException.class);
  }

  @Test
  void expiredLeaseCanBeReclaimedAndCountsAnotherAttempt() {
    var claimed = received().claim("worker-1", NOW, LEASE);
    var again = claimed.claim("worker-2", NOW.plus(LEASE), LEASE);
    assertThat(again.claimedBy()).contains("worker-2");
    assertThat(again.leaseUntil()).contains(NOW.plus(LEASE).plus(LEASE));
    assertThat(again.attempts()).isEqualTo(2);
    assertThat(again.rowVersion()).isEqualTo(3);
  }

  @Test
  void claimRejectsBadArguments() {
    var batch = received();
    assertThatThrownBy(() -> batch.claim(" ", NOW, LEASE))
        .isInstanceOf(InvalidRegistryDataException.class);
    assertThatThrownBy(() -> batch.claim("w".repeat(81), NOW, LEASE))
        .isInstanceOf(InvalidRegistryDataException.class);
    assertThatThrownBy(() -> batch.claim("w", NOW, Duration.ZERO))
        .isInstanceOf(InvalidRegistryDataException.class);
    assertThatThrownBy(() -> batch.claim("w", NOW, Duration.ofSeconds(-1)))
        .isInstanceOf(InvalidRegistryDataException.class);
    assertThatThrownBy(() -> batch.claim("w", null, LEASE))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void claimOnlyFromReceived() {
    var validated = received().validated(2, 2, 0, NOW);
    assertThatThrownBy(() -> validated.claim("w", NOW, LEASE))
        .isInstanceOf(InvalidTransitionException.class);
    var active = validated.activated(NOW);
    assertThatThrownBy(() -> active.claim("w", NOW, LEASE))
        .isInstanceOf(InvalidTransitionException.class);
    var rejected = validated.rejected("COUNT_MISMATCH", NOW);
    assertThatThrownBy(() -> rejected.claim("w", NOW, LEASE))
        .isInstanceOf(InvalidTransitionException.class);
  }

  @Test
  void releaseClearsLeaseButKeepsAttempts() {
    var released =
        received().claim("worker-1", NOW, LEASE).release("worker-1", NOW.plusSeconds(10));
    assertThat(released.claimedBy()).isEmpty();
    assertThat(released.leaseUntil()).isEmpty();
    assertThat(released.attempts()).isEqualTo(1);
    assertThat(released.rowVersion()).isEqualTo(3);
    assertThat(released.claim("worker-2", NOW.plusSeconds(11), LEASE).attempts()).isEqualTo(2);
  }

  @Test
  void releaseNeedsTheHolder() {
    var claimed = received().claim("worker-1", NOW, LEASE);
    assertThatThrownBy(() -> claimed.release("worker-2", NOW))
        .isInstanceOf(LeaseHeldException.class);
    assertThatThrownBy(() -> received().release("worker-1", NOW))
        .isInstanceOf(LeaseHeldException.class);
  }

  @Test
  void releaseOnlyFromReceived() {
    var validated = received().validated(1, 1, 0, NOW);
    assertThatThrownBy(() -> validated.release("w", NOW))
        .isInstanceOf(InvalidTransitionException.class);
  }

  @Test
  void validationClearsTheLeaseAndKeepsAttempts() {
    var validated =
        received().claim("worker-1", NOW, LEASE).validated(10, 9, 1, NOW.plusSeconds(5));
    assertThat(validated.status()).isEqualTo(BatchStatus.VALIDATED);
    assertThat(validated.claimedBy()).isEmpty();
    assertThat(validated.leaseUntil()).isEmpty();
    assertThat(validated.attempts()).isEqualTo(1);
    assertThat(validated.rowCount()).isEqualTo(10);
  }

  @Test
  void rejectionRecordsReasonCode() {
    var rejected = received().validated(5, 0, 5, NOW).rejected("NO_VALID_ROWS", NOW.plusSeconds(1));
    assertThat(rejected.status()).isEqualTo(BatchStatus.REJECTED);
    assertThat(rejected.rejectReason()).contains("NO_VALID_ROWS");
    assertThatThrownBy(() -> rejected.activated(NOW))
        .isInstanceOf(InvalidTransitionException.class);
  }

  @Test
  void rejectionReasonMustBeAShortUpperCaseCode() {
    var validated = received().validated(5, 0, 5, NOW);
    assertThatThrownBy(() -> validated.rejected(" ", NOW))
        .isInstanceOf(InvalidRegistryDataException.class);
    assertThatThrownBy(() -> validated.rejected("has spaces and 1234567890", NOW))
        .isInstanceOf(InvalidRegistryDataException.class);
    assertThatThrownBy(() -> validated.rejected("A".repeat(41), NOW))
        .isInstanceOf(InvalidRegistryDataException.class);
    assertThatThrownBy(() -> validated.rejected(null, NOW))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void activeBatchesCarryNoReason() {
    var active = received().validated(1, 1, 0, NOW).activated(NOW);
    assertThat(active.rejectReason()).isEmpty();
  }

  @Test
  void restoreRejectsInconsistentLease() {
    assertThatThrownBy(() -> restore(BatchStatus.RECEIVED, "w", null, 1, null))
        .isInstanceOf(InvalidRegistryDataException.class);
    assertThatThrownBy(() -> restore(BatchStatus.RECEIVED, null, NOW, 1, null))
        .isInstanceOf(InvalidRegistryDataException.class);
    assertThatThrownBy(() -> restore(BatchStatus.VALIDATED, "w", NOW, 1, null))
        .isInstanceOf(InvalidRegistryDataException.class);
    assertThatThrownBy(() -> restore(BatchStatus.RECEIVED, null, null, -1, null))
        .isInstanceOf(InvalidRegistryDataException.class);
    assertThatThrownBy(() -> restore(BatchStatus.RECEIVED, null, null, 0, "COUNT_MISMATCH"))
        .isInstanceOf(InvalidRegistryDataException.class);
    assertThatThrownBy(() -> restore(BatchStatus.REJECTED, null, null, 0, null))
        .isInstanceOf(InvalidRegistryDataException.class);
  }

  @Test
  void restoreAcceptsConsistentLease() {
    var batch = restore(BatchStatus.RECEIVED, "worker-1", NOW, 2, null);
    assertThat(batch.claimedBy()).contains("worker-1");
    assertThat(batch.attempts()).isEqualTo(2);
  }

  @Test
  void toStringHidesWorkerAndReason() {
    var text = received().claim("worker-secret-name", NOW, LEASE).toString();
    assertThat(text).doesNotContain("worker-secret-name");
  }

  private static RegistryImportBatch restore(
      BatchStatus status, String claimedBy, Instant leaseUntil, int attempts, String reason) {
    var counts = status == BatchStatus.RECEIVED ? 0 : 1;
    return RegistryImportBatch.restore(
        UUID.randomUUID(),
        "s",
        "k",
        UUID.randomUUID(),
        "a".repeat(64),
        LocalDate.parse("2026-12-01"),
        counts,
        counts,
        0,
        status,
        NOW,
        NOW,
        2,
        claimedBy,
        leaseUntil,
        attempts,
        reason);
  }
}
