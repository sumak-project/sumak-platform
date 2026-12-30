package ec.gob.sumak.votetally.application;

import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Request to register a tally run for a sealed set: idempotency key, voting process, seal version,
 * lowercase hexadecimal SHA-256 of the input set and the counting algorithm version.
 */
public record RegisterTallyRunCommand(
    UUID commandId,
    UUID processRef,
    int sealVersion,
    String inputSetHash,
    String algorithmVersion) {
  private static final Pattern SHA256_HEX = Pattern.compile("[0-9a-f]{64}");
  private static final Pattern ALGORITHM = Pattern.compile("[A-Za-z0-9._-]{1,40}");

  public RegisterTallyRunCommand {
    Objects.requireNonNull(commandId, "commandId");
    Objects.requireNonNull(processRef, "processRef");
    Objects.requireNonNull(inputSetHash, "inputSetHash");
    Objects.requireNonNull(algorithmVersion, "algorithmVersion");
    if (sealVersion < 1) {
      throw new IllegalArgumentException("sealVersion must be at least 1");
    }
    if (!SHA256_HEX.matcher(inputSetHash).matches()) {
      throw new IllegalArgumentException(
          "inputSetHash must be 64 lowercase hexadecimal characters");
    }
    if (!ALGORITHM.matcher(algorithmVersion).matches()) {
      throw new IllegalArgumentException("algorithmVersion is malformed");
    }
  }
}
