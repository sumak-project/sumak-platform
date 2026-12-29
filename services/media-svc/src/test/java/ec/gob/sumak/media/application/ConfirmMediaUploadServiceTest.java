package ec.gob.sumak.media.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.media.application.port.Caller;
import ec.gob.sumak.media.application.port.MediaEvent;
import ec.gob.sumak.media.application.port.StorageGateway.StoredObject;
import ec.gob.sumak.media.domain.IntentStatus;
import ec.gob.sumak.media.domain.MediaStatus;
import ec.gob.sumak.media.domain.ResourceKind;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ConfirmMediaUploadServiceTest {
  private final InMemoryMedia store = new InMemoryMedia();
  private final FakeStorage storage = new FakeStorage();
  private final CapturingOutbox outbox = new CapturingOutbox();
  private final DirectUnitOfWork unit = new DirectUnitOfWork();
  private final ConfirmMediaUploadService service =
      new ConfirmMediaUploadService(
          store, store, storage, outbox, unit, Fixtures.CLOCK, UUID::randomUUID);
  private final Caller caller = Fixtures.incidentOperator();
  private UploadIntentResult created;

  @BeforeEach
  void createAnIntent() {
    created =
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
                caller);
  }

  private ConfirmMediaUploadCommand confirm(UUID commandId, String sha) {
    return new ConfirmMediaUploadCommand(created.intentId(), sha, commandId);
  }

  private void objectStored(long size, String sha, String type) {
    storage.stored = Optional.of(new StoredObject(size, sha, type, "ver-1"));
  }

  @Test
  void aMatchingObjectMovesTheMediaToQuarantineAndWritesTheEvent() {
    objectStored(1024, Fixtures.SHA, "image/jpeg");
    var result = service.confirm(confirm(UUID.randomUUID(), Fixtures.SHA), caller);

    assertThat(result.status()).isEqualTo(MediaStatus.QUARANTINED);
    assertThat(result.reasonCode()).isNull();
    var media = store.media.get(created.mediaId());
    assertThat(media.status()).isEqualTo(MediaStatus.QUARANTINED);
    assertThat(media.objectVersion()).isEqualTo("ver-1");
    assertThat(store.intents.get(created.intentId()).status()).isEqualTo(IntentStatus.CONFIRMED);
    assertThat(outbox.events)
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.type()).isEqualTo(MediaEvent.Type.MEDIA_UPLOAD_CONFIRMED);
              assertThat(event.mediaRef()).isEqualTo(created.mediaId());
              assertThat(event.aggregateVersion()).isEqualTo(media.version());
            });
  }

  @Test
  void aMismatchRejectsTheMediaAndWritesTheRejectedEvent() {
    objectStored(999, Fixtures.SHA, "image/jpeg");
    var result = service.confirm(confirm(UUID.randomUUID(), Fixtures.SHA), caller);

    assertThat(result.status()).isEqualTo(MediaStatus.REJECTED);
    assertThat(result.reasonCode()).isEqualTo("SIZE_MISMATCH");
    assertThat(outbox.events)
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.type()).isEqualTo(MediaEvent.Type.MEDIA_REJECTED);
              assertThat(event.reasonCode()).isEqualTo("SIZE_MISMATCH");
            });
  }

  @Test
  void checksumAndTypeMismatchesHaveTheirOwnReasonCodes() {
    objectStored(1024, "b".repeat(64), "image/jpeg");
    assertThat(service.confirm(confirm(UUID.randomUUID(), Fixtures.SHA), caller).reasonCode())
        .isEqualTo("CHECKSUM_MISMATCH");
  }

  @Test
  void aClientDigestThatDiffersFromTheIntentIsRejected() {
    objectStored(1024, Fixtures.SHA, "image/jpeg");
    var result = service.confirm(confirm(UUID.randomUUID(), "c".repeat(64)), caller);
    assertThat(result.reasonCode()).isEqualTo("CHECKSUM_MISMATCH");
  }

  @Test
  void aWrongContentTypeIsRejected() {
    objectStored(1024, Fixtures.SHA, "application/pdf");
    assertThat(service.confirm(confirm(UUID.randomUUID(), Fixtures.SHA), caller).reasonCode())
        .isEqualTo("TYPE_MISMATCH");
  }

  @Test
  void aMissingObjectChangesNothing() {
    assertThatThrownBy(() -> service.confirm(confirm(UUID.randomUUID(), Fixtures.SHA), caller))
        .isInstanceOf(ObjectNotUploadedException.class);
    assertThat(store.media.get(created.mediaId()).status()).isEqualTo(MediaStatus.PENDING);
    assertThat(outbox.events).isEmpty();
  }

  @Test
  void aReplayReturnsTheStoredOutcomeWithoutAnotherEvent() {
    objectStored(1024, Fixtures.SHA, "image/jpeg");
    var id = UUID.randomUUID();
    var first = service.confirm(confirm(id, Fixtures.SHA), caller);
    var replay = service.confirm(confirm(id, Fixtures.SHA), caller);

    assertThat(replay).isEqualTo(first);
    assertThat(outbox.events).hasSize(1);
  }

  @Test
  void theSameCommandWithOtherContentIsAConflict() {
    objectStored(1024, Fixtures.SHA, "image/jpeg");
    var id = UUID.randomUUID();
    service.confirm(confirm(id, Fixtures.SHA), caller);
    assertThatThrownBy(() -> service.confirm(confirm(id, "d".repeat(64)), caller))
        .isInstanceOf(IdempotencyConflictException.class);
  }

  @Test
  void anAlreadyConfirmedIntentCannotBeConfirmedAgainWithAnotherCommand() {
    objectStored(1024, Fixtures.SHA, "image/jpeg");
    service.confirm(confirm(UUID.randomUUID(), Fixtures.SHA), caller);
    assertThatThrownBy(() -> service.confirm(confirm(UUID.randomUUID(), Fixtures.SHA), caller))
        .isInstanceOf(IntentNotActiveException.class);
  }

  @Test
  void onlyTheRequesterMayConfirmAndOthersSeeNotFound() {
    objectStored(1024, Fixtures.SHA, "image/jpeg");
    assertThatThrownBy(
            () ->
                service.confirm(
                    confirm(UUID.randomUUID(), Fixtures.SHA), Fixtures.incidentOperator()))
        .isInstanceOf(IntentNotFoundException.class);
  }

  @Test
  void anUnknownIntentIsNotFound() {
    var unknown = new ConfirmMediaUploadCommand(UUID.randomUUID(), Fixtures.SHA, UUID.randomUUID());
    assertThatThrownBy(() -> service.confirm(unknown, caller))
        .isInstanceOf(IntentNotFoundException.class);
  }
}
