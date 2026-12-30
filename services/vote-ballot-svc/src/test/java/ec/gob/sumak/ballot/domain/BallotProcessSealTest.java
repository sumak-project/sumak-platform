package ec.gob.sumak.ballot.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Domain rule of SealBallotSet: seal only at or after the deadline, once, never reopen. */
class BallotProcessSealTest {
  private static BallotProcessSnapshot ready() {
    return BallotProcessSnapshotTest.snapshot(
        BallotProcessSnapshotTest.HASH, BallotProcessSnapshotTest.options());
  }

  @Test
  void sealingBeforeTheDeadlineIsRejected() {
    var snapshot = ready();
    assertThatThrownBy(() -> snapshot.seal(BallotProcessSnapshotTest.CLOSES.minusMillis(1)))
        .isInstanceOf(BallotSetNotClosedException.class);
    assertThat(snapshot.state()).isEqualTo(SnapshotState.READY);
  }

  @Test
  void sealingAtTheDeadlineProducesASealedVersionOne() {
    var sealed = ready().seal(BallotProcessSnapshotTest.CLOSES);
    assertThat(sealed.state()).isEqualTo(SnapshotState.SEALED);
    assertThat(sealed.sealedVersion()).isEqualTo(1);
  }

  @Test
  void sealingKeepsTheOriginalSnapshotValues() {
    var original = ready();
    var sealed = original.seal(BallotProcessSnapshotTest.CLOSES.plusSeconds(60));
    assertThat(sealed.processId()).isEqualTo(original.processId());
    assertThat(sealed.snapshotHash()).isEqualTo(original.snapshotHash());
    assertThat(sealed.options()).isEqualTo(original.options());
    assertThat(sealed.closesAt()).isEqualTo(original.closesAt());
  }

  @Test
  void aSealedSetCannotBeSealedAgainOrReopened() {
    var sealed = ready().seal(BallotProcessSnapshotTest.CLOSES);
    assertThatThrownBy(() -> sealed.seal(BallotProcessSnapshotTest.CLOSES.plusSeconds(1)))
        .isInstanceOf(BallotSetSealedException.class);
    assertThat(SnapshotState.valueOf("SEALED")).isNotNull();
    assertThat(BallotProcessSnapshot.class.getMethods())
        .extracting(java.lang.reflect.Method::getName)
        .noneMatch(name -> name.toLowerCase().contains("reopen"));
  }

  @Test
  void restoreRebuildsAStoredStateAndRejectsAnInconsistentOne() {
    var original = ready();
    var restored = BallotProcessSnapshot.restore(original, SnapshotState.SEALED, 1);
    assertThat(restored.state()).isEqualTo(SnapshotState.SEALED);
    assertThat(restored.sealedVersion()).isEqualTo(1);
    assertThatThrownBy(() -> BallotProcessSnapshot.restore(original, SnapshotState.SEALED, null))
        .isInstanceOf(InvalidSnapshotException.class);
    assertThatThrownBy(() -> BallotProcessSnapshot.restore(original, SnapshotState.READY, 1))
        .isInstanceOf(InvalidSnapshotException.class);
  }

  @Test
  void aNeverSealedSnapshotHasNoSealedVersion() {
    assertThat(ready().sealedVersion()).isNull();
    assertThat(Instant.now()).isNotNull();
  }
}
