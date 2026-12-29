package ec.gob.sumak.ballot.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BallotProcessSnapshotTest {
  static final Instant OPENS = Instant.parse("2027-02-01T12:00:00Z");
  static final Instant CLOSES = Instant.parse("2027-02-01T20:00:00Z");
  static final String HASH = "a".repeat(64);

  static BallotProcessSnapshot snapshot(String hash, List<BallotOptionSnapshot> options) {
    return BallotProcessSnapshot.install(
        UUID.randomUUID(),
        "rule-1",
        "proto-1",
        new byte[] {1, 2},
        hash,
        new byte[] {3},
        OPENS,
        CLOSES,
        options);
  }

  static List<BallotOptionSnapshot> options() {
    return List.of(
        new BallotOptionSnapshot(UUID.randomUUID(), null),
        new BallotOptionSnapshot(UUID.randomUUID(), UUID.randomUUID()));
  }

  @Test
  void installedSnapshotIsReady() {
    var snapshot = snapshot(HASH, options());
    assertThat(snapshot.state()).isEqualTo(SnapshotState.READY);
    assertThat(snapshot.options()).hasSize(2);
  }

  @Test
  void closesMustBeAfterOpens() {
    assertThatThrownBy(
            () ->
                BallotProcessSnapshot.install(
                    UUID.randomUUID(),
                    "rule-1",
                    "proto-1",
                    new byte[] {1},
                    HASH,
                    new byte[] {3},
                    CLOSES,
                    CLOSES,
                    options()))
        .isInstanceOf(InvalidSnapshotException.class);
  }

  @Test
  void optionsAreRequiredAndDistinct() {
    assertThatThrownBy(() -> snapshot(HASH, List.of()))
        .isInstanceOf(InvalidSnapshotException.class);
    var ref = UUID.randomUUID();
    assertThatThrownBy(
            () ->
                snapshot(
                    HASH,
                    List.of(
                        new BallotOptionSnapshot(ref, null), new BallotOptionSnapshot(ref, null))))
        .isInstanceOf(InvalidSnapshotException.class);
  }

  @Test
  void hashMustBeLowercaseSha256Hex() {
    assertThatThrownBy(() -> snapshot("A".repeat(64), options()))
        .isInstanceOf(InvalidSnapshotException.class);
    assertThatThrownBy(() -> snapshot("abc", options()))
        .isInstanceOf(InvalidSnapshotException.class);
  }

  @Test
  void keyAndSignatureAreRequired() {
    assertThatThrownBy(
            () ->
                BallotProcessSnapshot.install(
                    UUID.randomUUID(),
                    "rule-1",
                    "proto-1",
                    new byte[0],
                    HASH,
                    new byte[] {3},
                    OPENS,
                    CLOSES,
                    options()))
        .isInstanceOf(InvalidSnapshotException.class);
    assertThatThrownBy(
            () ->
                BallotProcessSnapshot.install(
                    UUID.randomUUID(),
                    "rule-1",
                    "proto-1",
                    new byte[] {1},
                    HASH,
                    new byte[0],
                    OPENS,
                    CLOSES,
                    options()))
        .isInstanceOf(InvalidSnapshotException.class);
  }

  @Test
  void versionsAreRequiredAndBounded() {
    assertThatThrownBy(
            () ->
                BallotProcessSnapshot.install(
                    UUID.randomUUID(),
                    " ",
                    "proto-1",
                    new byte[] {1},
                    HASH,
                    new byte[] {3},
                    OPENS,
                    CLOSES,
                    options()))
        .isInstanceOf(InvalidSnapshotException.class);
    assertThatThrownBy(
            () ->
                BallotProcessSnapshot.install(
                    UUID.randomUUID(),
                    "rule-1",
                    "p".repeat(41),
                    new byte[] {1},
                    HASH,
                    new byte[] {3},
                    OPENS,
                    CLOSES,
                    options()))
        .isInstanceOf(InvalidSnapshotException.class);
  }

  @Test
  void sameHashIsTheSameSnapshotAndAnotherHashIsNot() {
    var first = snapshot(HASH, options());
    assertThat(first.hasSameHashAs(HASH)).isTrue();
    assertThat(first.hasSameHashAs("b".repeat(64))).isFalse();
  }

  @Test
  void toStringHidesKeyAndSignature() {
    assertThat(snapshot(HASH, options()).toString()).doesNotContain("[1, 2]").doesNotContain("[3]");
  }
}
