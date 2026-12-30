package ec.gob.sumak.ballot.domain;

import java.time.Instant;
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

  /** The signature bytes are deliberately absent. */
  @Override
  public String toString() {
    return "BallotSeal[" + processId + ", v" + sealVersion + ", " + ballotCount + " ballots]";
  }
}
