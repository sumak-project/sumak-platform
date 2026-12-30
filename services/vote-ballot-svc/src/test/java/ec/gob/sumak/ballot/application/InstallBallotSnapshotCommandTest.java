package ec.gob.sumak.ballot.application;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.ballot.domain.BallotOptionSnapshot;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class InstallBallotSnapshotCommandTest {
  private static final UUID COMMAND = UUID.randomUUID();
  private static final UUID PROCESS = UUID.randomUUID();
  private static final List<BallotOptionSnapshot> OPTIONS =
      List.of(new BallotOptionSnapshot(UUID.randomUUID(), null));

  private static InstallBallotSnapshotCommand command(byte[] key, byte[] signature) {
    return new InstallBallotSnapshotCommand(
        COMMAND,
        PROCESS,
        "rule-1",
        "proto-1",
        key,
        "a".repeat(64),
        signature,
        Instant.parse("2027-02-01T12:00:00Z"),
        Instant.parse("2027-02-01T20:00:00Z"),
        OPTIONS);
  }

  @Test
  void equalityComparesTheContentOfKeyAndSignature() {
    var first = command(new byte[] {1, 2}, new byte[] {3});
    var same = command(new byte[] {1, 2}, new byte[] {3});
    var other = command(new byte[] {1, 2}, new byte[] {4});
    assertThat(first).isEqualTo(same).hasSameHashCodeAs(same).isNotEqualTo(other);
  }

  @Test
  void toStringNeverShowsKeyOrSignatureBytes() {
    var text = command(new byte[] {1, 2}, new byte[] {3}).toString();
    assertThat(text).doesNotContain("[1, 2]").doesNotContain("[3]").doesNotContain("@");
  }
}
