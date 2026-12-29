package ec.gob.sumak.ballot.application;

import ec.gob.sumak.ballot.domain.BallotOptionSnapshot;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Request to install the snapshot of a process. {@code commandId} is the idempotency key. */
public record InstallBallotSnapshotCommand(
    UUID commandId,
    UUID processId,
    String ruleVersion,
    String protocolVersion,
    byte[] publicKey,
    String snapshotHash,
    byte[] signature,
    Instant opensAt,
    Instant closesAt,
    List<BallotOptionSnapshot> options) {

  /** Array components compare by content. */
  @Override
  public boolean equals(Object other) {
    return other instanceof InstallBallotSnapshotCommand that
        && Objects.equals(commandId, that.commandId)
        && Objects.equals(processId, that.processId)
        && Objects.equals(ruleVersion, that.ruleVersion)
        && Objects.equals(protocolVersion, that.protocolVersion)
        && Arrays.equals(publicKey, that.publicKey)
        && Objects.equals(snapshotHash, that.snapshotHash)
        && Arrays.equals(signature, that.signature)
        && Objects.equals(opensAt, that.opensAt)
        && Objects.equals(closesAt, that.closesAt)
        && Objects.equals(options, that.options);
  }

  @Override
  public int hashCode() {
    return 31
            * Objects.hash(
                commandId,
                processId,
                ruleVersion,
                protocolVersion,
                snapshotHash,
                opensAt,
                closesAt,
                options)
        + 17 * Arrays.hashCode(publicKey)
        + Arrays.hashCode(signature);
  }

  /** Key and signature bytes are deliberately absent. */
  @Override
  public String toString() {
    return "InstallBallotSnapshotCommand[" + commandId + ", " + processId + "]";
  }
}
