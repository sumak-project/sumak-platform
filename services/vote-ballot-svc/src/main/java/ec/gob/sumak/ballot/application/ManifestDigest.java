package ec.gob.sumak.ballot.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

/**
 * Canonical manifest of a sealed set: SHA-256 over a versioned header (process) followed by each
 * ballot commitment in the order the store streams them (by ballot id), length prefixed so two sets
 * cannot collide by concatenation. Only the final hash and the count leave this class.
 */
final class ManifestDigest {
  private final MessageDigest sha256;
  private long count;

  ManifestDigest(UUID processId) {
    Objects.requireNonNull(processId, "processId");
    try {
      sha256 = MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException missing) {
      throw new IllegalStateException("SHA-256 is unavailable", missing);
    }
    sha256.update(("sumak-ballot-manifest-v1|" + processId + "|").getBytes(StandardCharsets.UTF_8));
  }

  void add(byte[] ballotCommitment) {
    sha256.update(Integer.toString(ballotCommitment.length).getBytes(StandardCharsets.UTF_8));
    sha256.update((byte) ':');
    sha256.update(ballotCommitment);
    count++;
  }

  Result finish() {
    return new Result(HexFormat.of().formatHex(sha256.digest()), count);
  }

  record Result(String hash, long count) {}
}
