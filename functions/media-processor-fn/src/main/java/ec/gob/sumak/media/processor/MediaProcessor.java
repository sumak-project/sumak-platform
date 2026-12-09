package ec.gob.sumak.media.processor;

import ec.gob.sumak.media.processor.model.CompleteMediaValidationCommand;
import ec.gob.sumak.media.processor.model.InspectedObject;
import ec.gob.sumak.media.processor.model.ProcessMediaTask;
import ec.gob.sumak.media.processor.model.S3ObjectCreated;
import ec.gob.sumak.media.processor.model.ValidationOutcome;
import ec.gob.sumak.media.processor.port.DeduplicationPort;
import ec.gob.sumak.media.processor.port.MediaValidationPort;
import ec.gob.sumak.media.processor.port.ObjectInspectionPort;
import ec.gob.sumak.media.processor.port.QuarantineScanPort;
import ec.gob.sumak.media.processor.port.VariantDerivationPort;
import java.util.List;
import java.util.Objects;

public final class MediaProcessor {
  private final ObjectInspectionPort inspection;
  private final QuarantineScanPort quarantineScan;
  private final VariantDerivationPort variantDerivation;
  private final DeduplicationPort deduplication;
  private final MediaValidationPort mediaValidation;

  public MediaProcessor(
      ObjectInspectionPort inspection,
      QuarantineScanPort quarantineScan,
      VariantDerivationPort variantDerivation,
      DeduplicationPort deduplication,
      MediaValidationPort mediaValidation) {
    this.inspection = Objects.requireNonNull(inspection);
    this.quarantineScan = Objects.requireNonNull(quarantineScan);
    this.variantDerivation = Objects.requireNonNull(variantDerivation);
    this.deduplication = Objects.requireNonNull(deduplication);
    this.mediaValidation = Objects.requireNonNull(mediaValidation);
  }

  public ProcessingResult process(ProcessMediaTask task, S3ObjectCreated event) {
    requireMatchingObject(task, event);
    String deduplicationId = event.deduplicationId();
    if (!deduplication.claim(deduplicationId)) {
      return ProcessingResult.DUPLICATE;
    }

    try {
      InspectedObject object = inspection.inspect(event);
      String rejection = rejectionReason(task, object);
      if (rejection == null && !quarantineScan.isSafe(object)) {
        rejection = "QUARANTINE_SCAN_FAILED";
      }

      List<String> variants =
          rejection == null ? variantDerivation.deriveSafeVariants(object) : List.of();
      mediaValidation.complete(
          new CompleteMediaValidationCommand(
              task.mediaId(),
              object.objectVersion(),
              object.sha256(),
              object.size(),
              object.contentType(),
              rejection == null ? ValidationOutcome.READY : ValidationOutcome.REJECTED,
              variants,
              task.taskId(),
              rejection));
      return rejection == null ? ProcessingResult.READY : ProcessingResult.REJECTED;
    } catch (RuntimeException failure) {
      deduplication.release(deduplicationId);
      throw failure;
    }
  }

  private static void requireMatchingObject(ProcessMediaTask task, S3ObjectCreated event) {
    if (!task.bucket().equals(event.bucket())
        || !task.key().equals(event.key())
        || !task.objectVersion().equals(event.objectVersion())) {
      throw new IllegalArgumentException("S3 event does not match the requested object");
    }
  }

  private static String rejectionReason(ProcessMediaTask task, InspectedObject object) {
    if (!task.bucket().equals(object.bucket())
        || !task.key().equals(object.key())
        || !task.objectVersion().equals(object.objectVersion())) {
      return "OBJECT_IDENTITY_MISMATCH";
    }
    if (!task.expectedSha256().equalsIgnoreCase(object.sha256())) {
      return "CHECKSUM_MISMATCH";
    }
    if (object.size() > task.maximumSize()) {
      return "SIZE_LIMIT_EXCEEDED";
    }
    if (!task.expectedContentType().equalsIgnoreCase(object.contentType())) {
      return "CONTENT_TYPE_MISMATCH";
    }
    return null;
  }

  public enum ProcessingResult {
    READY,
    REJECTED,
    DUPLICATE
  }
}
