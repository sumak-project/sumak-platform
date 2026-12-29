package ec.gob.sumak.registry.application;

import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Request to register a roll import: the idempotency key, the media-svc reference of the file and
 * the lowercase hexadecimal SHA-256 of that file.
 */
public record RequestRegistryImportCommand(UUID commandId, UUID mediaRef, String digest) {
  private static final Pattern SHA256_HEX = Pattern.compile("[0-9a-f]{64}");

  public RequestRegistryImportCommand {
    Objects.requireNonNull(commandId, "commandId");
    Objects.requireNonNull(mediaRef, "mediaRef");
    Objects.requireNonNull(digest, "digest");
    if (!SHA256_HEX.matcher(digest).matches()) {
      throw new IllegalArgumentException("digest must be 64 lowercase hexadecimal characters");
    }
  }
}
