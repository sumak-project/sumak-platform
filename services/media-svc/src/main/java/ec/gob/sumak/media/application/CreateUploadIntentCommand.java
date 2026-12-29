package ec.gob.sumak.media.application;

import ec.gob.sumak.media.domain.ResourceKind;
import java.util.Objects;
import java.util.UUID;

public record CreateUploadIntentCommand(
    ResourceKind resourceKind, String contentType, long sizeBytes, String sha256, UUID commandId) {
  public CreateUploadIntentCommand {
    Objects.requireNonNull(resourceKind, "resourceKind");
    Objects.requireNonNull(commandId, "commandId");
    if (contentType == null || contentType.isBlank()) {
      throw new IllegalArgumentException("content_type must not be blank");
    }
    if (sha256 == null || !sha256.matches("[0-9a-f]{64}")) {
      throw new IllegalArgumentException("sha256 must be 64 lowercase hex characters");
    }
  }
}
