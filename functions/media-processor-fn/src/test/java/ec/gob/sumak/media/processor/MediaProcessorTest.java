package ec.gob.sumak.media.processor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MediaProcessorTest {
  private final ObjectInspectionPort inspection = mock(ObjectInspectionPort.class);
  private final QuarantineScanPort scan = mock(QuarantineScanPort.class);
  private final VariantDerivationPort variants = mock(VariantDerivationPort.class);
  private final DeduplicationPort deduplication = mock(DeduplicationPort.class);
  private final MediaValidationPort validation = mock(MediaValidationPort.class);
  private final MediaProcessor processor =
      new MediaProcessor(inspection, scan, variants, deduplication, validation);
  private final ProcessMediaTask task =
      new ProcessMediaTask(
          "task-1", 1, 1, "media-1", "bucket", "key", "v1", "abc123", 100, "image/png");
  private final S3ObjectCreated event = new S3ObjectCreated("bucket", "key", "v1", "event-1");
  private final InspectedObject inspected =
      new InspectedObject("bucket", "key", "v1", "abc123", 50, "image/png");

  @BeforeEach
  void configureDefaultPorts() {
    when(deduplication.claim(event.deduplicationId())).thenReturn(true);
    when(inspection.inspect(event)).thenReturn(inspected);
    when(scan.isSafe(inspected)).thenReturn(true);
    when(variants.deriveSafeVariants(inspected)).thenReturn(List.of("thumbnail", "preview"));
  }

  @Test
  void matchingSafeObjectCompletesReadyOnceWithVariants() {
    assertThat(processor.process(task, event)).isEqualTo(MediaProcessor.ProcessingResult.READY);
    verify(validation, times(1)).complete(any(CompleteMediaValidationCommand.class));
    var captor = org.mockito.ArgumentCaptor.forClass(CompleteMediaValidationCommand.class);
    verify(validation).complete(captor.capture());
    assertThat(captor.getValue().outcome()).isEqualTo(ValidationOutcome.READY);
    assertThat(captor.getValue().variants()).containsExactly("thumbnail", "preview");
  }

  @Test
  void duplicateDoesNotRepeatEffect() {
    when(deduplication.claim(event.deduplicationId())).thenReturn(false);
    assertThat(processor.process(task, event)).isEqualTo(MediaProcessor.ProcessingResult.DUPLICATE);
    verify(inspection, never()).inspect(any());
    verify(validation, never()).complete(any());
  }

  @Test
  void invalidMetadataAndQuarantineRejectWithoutVariants() {
    var badCases =
        List.of(
            new InspectedObject("bucket", "key", "v1", "wrong", 50, "image/png"),
            new InspectedObject("bucket", "key", "v1", "abc123", 101, "image/png"),
            new InspectedObject("bucket", "key", "v1", "abc123", 50, "image/jpeg"));
    for (InspectedObject object : badCases) {
      when(inspection.inspect(event)).thenReturn(object);
      assertRejectedAndNoVariants();
    }

    when(inspection.inspect(event)).thenReturn(inspected);
    when(scan.isSafe(inspected)).thenReturn(false);
    assertRejectedAndNoVariants();
  }

  @Test
  void callbackFailureReleasesDeduplicationForRetry() {
    doThrow(new IllegalStateException("callback failed")).when(validation).complete(any());
    assertThatThrownBy(() -> processor.process(task, event))
        .isInstanceOf(IllegalStateException.class);
    verify(deduplication).release(event.deduplicationId());
  }

  @Test
  void mismatchedS3IdentityFailsBeforeInspection() {
    var mismatched = new S3ObjectCreated("other-bucket", "key", "v1", "event-1");
    assertThatThrownBy(() -> processor.process(task, mismatched))
        .isInstanceOf(IllegalArgumentException.class);
    verify(inspection, never()).inspect(any());
    verify(deduplication, never()).claim(any());
  }

  @Test
  void taskRequiresSchemaVersionOne() {
    assertThatThrownBy(
            () ->
                new ProcessMediaTask(
                    "task-1", 2, 1, "media-1", "bucket", "key", "v1", "abc123", 100, "image/png"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("schemaVersion 1");
  }

  private void assertRejectedAndNoVariants() {
    assertThat(processor.process(task, event)).isEqualTo(MediaProcessor.ProcessingResult.REJECTED);
    var captor = org.mockito.ArgumentCaptor.forClass(CompleteMediaValidationCommand.class);
    verify(validation, times(1)).complete(captor.capture());
    assertThat(captor.getValue().outcome()).isEqualTo(ValidationOutcome.REJECTED);
    assertThat(captor.getValue().variants()).isEmpty();
    verify(variants, never()).deriveSafeVariants(any());
    org.mockito.Mockito.reset(validation, variants);
  }
}
