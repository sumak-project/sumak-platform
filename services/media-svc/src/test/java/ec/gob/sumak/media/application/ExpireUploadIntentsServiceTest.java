package ec.gob.sumak.media.application;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.media.application.port.MediaEvent;
import ec.gob.sumak.media.domain.IntentStatus;
import ec.gob.sumak.media.domain.MediaStatus;
import ec.gob.sumak.media.domain.ResourceKind;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ExpireUploadIntentsServiceTest {
  private final InMemoryMedia store = new InMemoryMedia();
  private final FakeStorage storage = new FakeStorage();
  private final CapturingOutbox outbox = new CapturingOutbox();
  private final DirectUnitOfWork unit = new DirectUnitOfWork();
  private final Duration ttl = Duration.ofSeconds(300);
  private final Duration grace = Duration.ofMinutes(60);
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
                ttl)
            .create(
                new CreateUploadIntentCommand(
                    ResourceKind.INCIDENT, "image/jpeg", 1024, Fixtures.SHA, UUID.randomUUID()),
                Fixtures.incidentOperator());
  }

  private ExpireUploadIntentsService at(long secondsAfter) {
    return new ExpireUploadIntentsService(
        store,
        storage,
        outbox,
        unit,
        Clock.offset(Fixtures.CLOCK, Duration.ofSeconds(secondsAfter)),
        UUID::randomUUID,
        grace,
        50);
  }

  @Test
  void anIntentPastExpiryPlusGraceExpiresDeletesTheMediaAndWritesMediaExpired() {
    int expired = at(300 + 3600).expireDue();

    assertThat(expired).isEqualTo(1);
    assertThat(store.intents.get(created.intentId()).status()).isEqualTo(IntentStatus.EXPIRED);
    var media = store.media.get(created.mediaId());
    assertThat(media.status()).isEqualTo(MediaStatus.DELETED);
    assertThat(outbox.events)
        .singleElement()
        .satisfies(
            e -> {
              assertThat(e.type()).isEqualTo(MediaEvent.Type.MEDIA_EXPIRED);
              assertThat(e.mediaRef()).isEqualTo(created.mediaId());
              assertThat(e.status()).isEqualTo(MediaStatus.DELETED);
              assertThat(e.aggregateVersion()).isEqualTo(media.version());
            });
    assertThat(storage.aborted).hasSize(1);
  }

  @Test
  void anIntentWithinTheRefreshGraceStaysIssuedSoItCanStillBeRefreshed() {
    assertThat(at(300 + 60).expireDue()).isZero();
    assertThat(store.intents.get(created.intentId()).status()).isEqualTo(IntentStatus.ISSUED);
    assertThat(outbox.events).isEmpty();
  }

  @Test
  void aStorageFailureDuringCleanupDoesNotUndoTheExpiry() {
    storage.down = true;
    assertThat(at(300 + 3600).expireDue()).isEqualTo(1);
    assertThat(outbox.events).hasSize(1);
  }
}
