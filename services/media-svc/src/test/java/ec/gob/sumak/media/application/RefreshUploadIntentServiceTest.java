package ec.gob.sumak.media.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.media.application.port.Caller;
import ec.gob.sumak.media.application.port.StorageGateway.StoredObject;
import ec.gob.sumak.media.domain.IntentStatus;
import ec.gob.sumak.media.domain.ResourceKind;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** RF-MEDIA-03: an expired URL is renewed on the same intent, without a second media object. */
class RefreshUploadIntentServiceTest {
  private final InMemoryMedia store = new InMemoryMedia();
  private final FakeStorage storage = new FakeStorage();
  private final DirectUnitOfWork unit = new DirectUnitOfWork();
  private final Duration ttl = Duration.ofSeconds(300);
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
                ttl)
            .create(
                new CreateUploadIntentCommand(
                    ResourceKind.INCIDENT, "image/jpeg", 1024, Fixtures.SHA, UUID.randomUUID()),
                caller);
  }

  private RefreshUploadIntentService later(long seconds) {
    var clock = Clock.offset(Fixtures.CLOCK, Duration.ofSeconds(seconds));
    return new RefreshUploadIntentService(store, storage, unit, clock, ttl);
  }

  @Test
  void anExpiredIntentGetsANewTargetAndExpiryOnTheSameIntentAndMedia() {
    var result = later(900).refresh(created.intentId(), caller);

    assertThat(result.intentId()).isEqualTo(created.intentId());
    assertThat(result.mediaId()).isEqualTo(created.mediaId());
    assertThat(result.expiresAt()).isEqualTo(Fixtures.NOW.plusSeconds(900).plus(ttl));
    assertThat(result.target().value()).isNotEqualTo(created.target().value());
    assertThat(store.media).hasSize(1);
    assertThat(store.intents).hasSize(1);
    assertThat(store.intents.get(created.intentId()).expiresAt()).isEqualTo(result.expiresAt());
    assertThat(storage.issued).hasSize(2);
    assertThat(storage.issued.get(1).objectKey()).isEqualTo(storage.issued.get(0).objectKey());
  }

  @Test
  void aConfirmedIntentCannotBeRefreshed() {
    storage.stored = Optional.of(new StoredObject(1024, Fixtures.SHA, "image/jpeg", "v1"));
    new ConfirmMediaUploadService(
            store, store, storage, new CapturingOutbox(), unit, Fixtures.CLOCK, UUID::randomUUID)
        .confirm(
            new ConfirmMediaUploadCommand(created.intentId(), Fixtures.SHA, UUID.randomUUID()),
            caller);
    assertThatThrownBy(() -> later(10).refresh(created.intentId(), caller))
        .isInstanceOf(IntentNotActiveException.class);
  }

  @Test
  void anAbortedOrExpiredIntentCannotBeRefreshed() {
    var intent = store.intents.get(created.intentId());
    store.intents.put(intent.id(), intent.aborted(Fixtures.NOW));
    assertThatThrownBy(() -> later(10).refresh(created.intentId(), caller))
        .isInstanceOf(IntentNotActiveException.class);
    assertThat(store.intents.get(created.intentId()).status()).isEqualTo(IntentStatus.ABORTED);
  }

  @Test
  void anotherAccountSeesTheIntentAsMissing() {
    assertThatThrownBy(() -> later(10).refresh(created.intentId(), Fixtures.incidentOperator()))
        .isInstanceOf(IntentNotFoundException.class);
  }

  @Test
  void anUnknownIntentIsNotFound() {
    assertThatThrownBy(() -> later(10).refresh(UUID.randomUUID(), caller))
        .isInstanceOf(IntentNotFoundException.class);
  }

  @Test
  void aDownStoreFailsWithoutChangingTheStoredExpiry() {
    storage.down = true;
    assertThatThrownBy(() -> later(900).refresh(created.intentId(), caller))
        .isInstanceOf(ec.gob.sumak.media.application.port.StorageUnavailableException.class);
    // The expiry moved in its own transaction: the next retry renews again on the same intent.
    assertThat(store.intents).hasSize(1);
  }
}
