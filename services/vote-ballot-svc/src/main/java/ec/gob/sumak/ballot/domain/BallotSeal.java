package ec.gob.sumak.ballot.domain;

import java.time.Instant;
import java.util.Arrays;
import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Final seal of a process: version, manifest hash and ballot count. The manifest is process level;
 * it holds no per-ballot value and no voter data. {@code signature} stays empty until the signature
 * protocol is reviewed (no homemade crypto).
 */
public record BallotSeal(
    UUID processId,
    int sealVersion,
    String manifestHash,
    long ballotCount,
    byte[] signature,
    Instant sealedAt) {
  private static final Pattern SHA256_HEX = Pattern.compile("[0-9a-f]{64}");

  public BallotSeal {
    Objects.requireNonNull(processId, "processId");
    Objects.requireNonNull(sealedAt, "sealedAt");
    if (sealVersion < 1) {
      throw new InvalidSnapshotException("seal version must be positive");
    }
    if (manifestHash == null || !SHA256_HEX.matcher(manifestHash).matches()) {
      throw new InvalidSnapshotException("manifest hash must be 64 lowercase hex characters");
    }
    if (ballotCount < 0) {
      throw new InvalidSnapshotException("ballot count cannot be negative");
    }
    signature = signature == null ? new byte[0] : signature.clone();
  }

  @Override
  public byte[] signature() {
    return signature.clone();
  }

  @Override
  public boolean equals(Object other) {
    return other instanceof BallotSeal seal
        && sealVersion == seal.sealVersion
        && ballotCount == seal.ballotCount
        && processId.equals(seal.processId)
        && manifestHash.equals(seal.manifestHash)
        && sealedAt.equals(seal.sealedAt)
        && Arrays.equals(signature, seal.signature);
  }

  @Override
  public int hashCode() {
    return Objects.hash(processId, sealVersion, manifestHash, ballotCount, sealedAt) * 31
        + Arrays.hashCode(signature);
  }

  /** Array components compare by content. */
  @Override
  public boolean equals(Object other) {
    return other instanceof BallotSeal that
        && sealVersion == that.sealVersion
        && ballotCount == that.ballotCount
        && processId.equals(that.processId)
        && manifestHash.equals(that.manifestHash)
        && Arrays.equals(signature, that.signature)
        && sealedAt.equals(that.sealedAt);
  }

  @Override
  public int hashCode() {
    return 31 * Objects.hash(processId, sealVersion, manifestHash, ballotCount, sealedAt)
        + Arrays.hashCode(signature);
  }

  /** The signature bytes are deliberately absent. */
  @Override
  public String toString() {
    return "BallotSeal[" + processId + ", v" + sealVersion + ", " + ballotCount + " ballots]";
  }
}
