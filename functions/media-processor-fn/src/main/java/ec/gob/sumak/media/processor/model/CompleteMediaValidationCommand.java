package ec.gob.sumak.media.processor.model;

import java.util.List;

public record CompleteMediaValidationCommand(
    String mediaId,
    String objectVersion,
    String sha256,
    long size,
    String contentType,
    ValidationOutcome outcome,
    List<String> variants,
    String taskId,
    String rejectionReason) {

  public CompleteMediaValidationCommand {
    variants = List.copyOf(variants);
  }
}
