package ec.gob.sumak.ballot.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Canonical manifest of a sealed set: SHA-256 over a versioned header (process) followed by each
 * ballot commitment in the order the store streams them (by ballot id), length prefixed so two sets
 * cannot collide by concatenation. Only the final hash and the count leave this class. The digest
 * is a local variable of {@link #of}: no shared mutable state.
 */
final class ManifestDigest {
  private ManifestDigest() {}

  /** Feeds every commitment from {@code source} into the manifest and returns hash and count. */
  static Result of(UUID processId, Consumer<Consumer<byte[]>> source) {
    Objects.requireNonNull(processId, "processId");
    MessageDigest sha256;
    try {
      sha256 = MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException missing) {
      throw new IllegalStateException("SHA-256 is unavailable", missing);
    }
    sha256.update(("sumak-ballot-manifest-v1|" + processId + "|").getBytes(StandardCharsets.UTF_8));
    long[] count = {0};
    source.accept(
        commitment -> {
          sha256.update(Integer.toString(commitment.length).getBytes(StandardCharsets.UTF_8));
          sha256.update((byte) ':');
          sha256.update(commitment);
          count[0]++;
        });
    return new Result(HexFormat.of().formatHex(sha256.digest()), count[0]);
  }

  record Result(String hash, long count) {}
}
