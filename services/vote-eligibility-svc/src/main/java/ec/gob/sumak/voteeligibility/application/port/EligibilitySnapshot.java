package ec.gob.sumak.voteeligibility.application.port;

import java.util.Arrays;
import java.util.Objects;

/**
 * The frozen, process-level snapshot installed in the urna. {@code signedSnapshot} and {@code
 * publicKey} are opaque bytes; {@code snapshotHash} is the lowercase hexadecimal SHA-256. It holds
 * no voter data: the eligible set never leaves this service.
 */
public record EligibilitySnapshot(byte[] signedSnapshot, String snapshotHash, byte[] publicKey) {
  public EligibilitySnapshot {
    Objects.requireNonNull(signedSnapshot, "signedSnapshot");
    Objects.requireNonNull(snapshotHash, "snapshotHash");
    Objects.requireNonNull(publicKey, "publicKey");
    signedSnapshot = signedSnapshot.clone();
    publicKey = publicKey.clone();
  }

  @Override
  public byte[] signedSnapshot() {
    return signedSnapshot.clone();
  }

  @Override
  public byte[] publicKey() {
    return publicKey.clone();
  }

  @Override
  public boolean equals(Object other) {
    return other instanceof EligibilitySnapshot that
        && Arrays.equals(signedSnapshot, that.signedSnapshot)
        && snapshotHash.equals(that.snapshotHash)
        && Arrays.equals(publicKey, that.publicKey);
  }

  @Override
  public int hashCode() {
    return 31 * (31 * Arrays.hashCode(signedSnapshot) + snapshotHash.hashCode())
        + Arrays.hashCode(publicKey);
  }

  @Override
  public String toString() {
    return "EligibilitySnapshot[snapshotHash=" + snapshotHash + "]";
  }
}
