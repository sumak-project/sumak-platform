package ec.gob.sumak.media.application;

import java.util.Objects;
import java.util.UUID;

public record ConfirmMediaUploadCommand(UUID intentId, String sha256, UUID commandId) {
  public ConfirmMediaUploadCommand {
    Objects.requireNonNull(intentId, "intentId");
    Objects.requireNonNull(commandId, "commandId");
    if (sha256 == null || !sha256.matches("[0-9a-f]{64}")) {
      throw new IllegalArgumentException("sha256 must be 64 lowercase hex characters");
    }
  }
}
