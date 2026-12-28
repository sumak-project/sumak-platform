package ec.gob.sumak.media.application;

import ec.gob.sumak.media.domain.CaptureMetadata;
import ec.gob.sumak.media.domain.MediaVariant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** The verdict of the validation worker for one exact stored object. */
public record CompleteMediaValidationCommand(
    UUID mediaId,
    String objectVersion,
    String sha256,
    long sizeBytes,
    String contentType,
    Outcome outcome,
    String reasonCode,
    List<MediaVariant> variants,
    UUID taskId,
    CaptureMetadata capture) {

  public enum Outcome {
    ACCEPTED,
    REJECTED
  }

  public CompleteMediaValidationCommand {
    Objects.requireNonNull(mediaId, "mediaId");
    Objects.requireNonNull(outcome, "outcome");
    Objects.requireNonNull(taskId, "taskId");
    if (objectVersion == null || objectVersion.isBlank()) {
      throw new IllegalArgumentException("object_version must not be blank");
    }
    if (sha256 == null || !sha256.matches("[0-9a-f]{64}")) {
      throw new IllegalArgumentException("sha256 must be 64 lowercase hex characters");
    }
    if (contentType == null || contentType.isBlank()) {
      throw new IllegalArgumentException("content_type must not be blank");
    }
    if (outcome == Outcome.REJECTED && (reasonCode == null || reasonCode.isBlank())) {
      throw new IllegalArgumentException("a rejection needs a reason code");
    }
    variants = variants == null ? List.of() : List.copyOf(variants);
  }
}
