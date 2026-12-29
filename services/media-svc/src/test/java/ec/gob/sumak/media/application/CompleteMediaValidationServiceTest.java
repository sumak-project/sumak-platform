package ec.gob.sumak.media.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.media.application.CompleteMediaValidationCommand.Outcome;
import ec.gob.sumak.media.application.port.Caller;
import ec.gob.sumak.media.application.port.MediaEvent;
import ec.gob.sumak.media.application.port.StorageGateway.StoredObject;
import ec.gob.sumak.media.domain.CaptureMetadata;
import ec.gob.sumak.media.domain.InvalidTransitionException;
import ec.gob.sumak.media.domain.MediaStatus;
import ec.gob.sumak.media.domain.MediaVariant;
import ec.gob.sumak.media.domain.ResourceKind;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CompleteMediaValidationServiceTest {
  private final InMemoryMedia store = new InMemoryMedia();
  private final FakeStorage storage = new FakeStorage();
  private final CapturingOutbox outbox = new CapturingOutbox();
  private final DirectUnitOfWork unit = new DirectUnitOfWork();
  private final CompleteMediaValidationService service =
      new CompleteMediaValidationService(
          store, store, outbox, unit, Fixtures.CLOCK, UUID::randomUUID);
  private final Caller operator = Fixtures.incidentOperator();
  private final Caller processor = Fixtures.processor();
  private UUID mediaId;

  @BeforeEach
  void aQuarantinedMedia() {
    var created =
        new CreateUploadIntentService(
                store,
                store,
                storage,
                unit,
                Fixtures.CLOCK,
                UploadPolicy.parse(Fixtures.LIMITS),
                Duration.ofSeconds(300))
            .create(
                new CreateUploadIntentCommand(
                    ResourceKind.INCIDENT, "image/jpeg", 1024, Fixtures.SHA, UUID.randomUUID()),
                operator);
    storage.stored = Optional.of(new StoredObject(1024, Fixtures.SHA, "image/jpeg", "ver-1"));
    new ConfirmMediaUploadService(
            store, store, storage, outbox, unit, Fixtures.CLOCK, UUID::randomUUID)
        .confirm(
            new ConfirmMediaUploadCommand(created.intentId(), Fixtures.SHA, UUID.randomUUID()),
            operator);
    mediaId = created.mediaId();
    outbox.events.clear();
  }

  private CompleteMediaValidationCommand accepted(UUID taskId) {
    return new CompleteMediaValidationCommand(
        mediaId,
        "ver-1",
        Fixtures.SHA,
        1024,
        "image/jpeg",
        Outcome.ACCEPTED,
        null,
        List.of(
            new MediaVariant(
                "THUMBNAIL", "incident/" + mediaId + "/thumb", "c".repeat(64), 10, "image/jpeg")),
        taskId,
        new CaptureMetadata(Instant.parse("2026-12-27T08:00:00Z"), -0.18, -78.46));
  }

  @Test
  void anAcceptedValidationMovesQuarantinedToReadyAndWritesMediaUploaded() {
    var result = service.complete(accepted(UUID.randomUUID()), processor);

    assertThat(result.status()).isEqualTo(MediaStatus.READY);
    var media = store.media.get(mediaId);
    assertThat(media.status()).isEqualTo(MediaStatus.READY);
    assertThat(media.approvedAt()).isEqualTo(Fixtures.NOW);
    assertThat(media.capture().latitude()).isEqualTo(-0.18);
    assertThat(store.variants.get(mediaId)).hasSize(1);
    assertThat(result.version()).isEqualTo(media.version());
    assertThat(outbox.events)
        .singleElement()
        .satisfies(
            e -> {
              assertThat(e.type()).isEqualTo(MediaEvent.Type.MEDIA_UPLOADED);
              assertThat(e.mediaRef()).isEqualTo(mediaId);
              assertThat(e.status()).isEqualTo(MediaStatus.READY);
              assertThat(e.resourceKind()).isEqualTo(ResourceKind.INCIDENT);
              assertThat(e.aggregateVersion()).isEqualTo(media.version());
            });
  }

  @Test
  void aRejectedOutcomeMovesToRejectedAndWritesMediaRejectedWithTheReason() {
    var command =
        new CompleteMediaValidationCommand(
            mediaId,
            "ver-1",
            Fixtures.SHA,
            1024,
            "image/jpeg",
            Outcome.REJECTED,
            "MALWARE",
            List.of(),
            UUID.randomUUID(),
            null);
    var result = service.complete(command, processor);

    assertThat(result.status()).isEqualTo(MediaStatus.REJECTED);
    assertThat(outbox.events)
        .singleElement()
        .satisfies(
            e -> {
              assertThat(e.type()).isEqualTo(MediaEvent.Type.MEDIA_REJECTED);
              assertThat(e.reasonCode()).isEqualTo("MALWARE");
              assertThat(e.status()).isEqualTo(MediaStatus.REJECTED);
            });
  }

  @Test
  void aRetryWithTheSameTaskReturnsTheSameAnswerWithoutAnotherEvent() {
    var task = UUID.randomUUID();
    var first = service.complete(accepted(task), processor);
    var second = service.complete(accepted(task), processor);

    assertThat(second).isEqualTo(first);
    assertThat(outbox.events).hasSize(1);
  }

  @Test
  void theSameTaskWithOtherContentIsAConflict() {
    var task = UUID.randomUUID();
    service.complete(accepted(task), processor);
    var other =
        new CompleteMediaValidationCommand(
            mediaId,
            "ver-1",
            Fixtures.SHA,
            1024,
            "image/jpeg",
            Outcome.REJECTED,
            "MALWARE",
            List.of(),
            task,
            null);
    assertThatThrownBy(() -> service.complete(other, processor))
        .isInstanceOf(IdempotencyConflictException.class);
  }

  @Test
  void aSecondTaskOnAnAlreadyDecidedMediaIsAnInvalidTransition() {
    service.complete(accepted(UUID.randomUUID()), processor);
    assertThatThrownBy(() -> service.complete(accepted(UUID.randomUUID()), processor))
        .isInstanceOf(InvalidTransitionException.class);
  }

  @Test
  void anAcceptedOutcomeForADifferentObjectIsRejectedWithTheMismatchReason() {
    var wrongVersion =
        new CompleteMediaValidationCommand(
            mediaId,
            "ver-2",
            Fixtures.SHA,
            1024,
            "image/jpeg",
            Outcome.ACCEPTED,
            null,
            List.of(),
            UUID.randomUUID(),
            null);
    var result = service.complete(wrongVersion, processor);

    assertThat(result.status()).isEqualTo(MediaStatus.REJECTED);
    assertThat(outbox.events.get(0).reasonCode()).isEqualTo("OBJECT_VERSION_MISMATCH");
    assertThat(store.variants.get(mediaId)).isEmpty();
  }

  @Test
  void checksumSizeAndTypeMismatchesAreRejected() {
    var badSize =
        new CompleteMediaValidationCommand(
            mediaId,
            "ver-1",
            Fixtures.SHA,
            5,
            "image/jpeg",
            Outcome.ACCEPTED,
            null,
            List.of(),
            UUID.randomUUID(),
            null);
    service.complete(badSize, processor);
    assertThat(outbox.events.get(0).reasonCode()).isEqualTo("SIZE_MISMATCH");
  }

  @Test
  void anUnknownMediaIsNotFound() {
    var unknown =
        new CompleteMediaValidationCommand(
            UUID.randomUUID(),
            "ver-1",
            Fixtures.SHA,
            1024,
            "image/jpeg",
            Outcome.ACCEPTED,
            null,
            List.of(),
            UUID.randomUUID(),
            null);
    assertThatThrownBy(() -> service.complete(unknown, processor))
        .isInstanceOf(IntentNotFoundException.class);
  }

  @Test
  void aRejectedOutcomeNeedsAReasonCode() {
    assertThatThrownBy(
            () ->
                new CompleteMediaValidationCommand(
                    mediaId,
                    "ver-1",
                    Fixtures.SHA,
                    1024,
                    "image/jpeg",
                    Outcome.REJECTED,
                    " ",
                    List.of(),
                    UUID.randomUUID(),
                    null))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
