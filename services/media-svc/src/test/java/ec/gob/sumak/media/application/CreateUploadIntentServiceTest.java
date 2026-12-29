package ec.gob.sumak.media.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.media.application.port.CallerRejectedException;
import ec.gob.sumak.media.application.port.InstitutionalRole;
import ec.gob.sumak.media.application.port.StorageUnavailableException;
import ec.gob.sumak.media.domain.IntentStatus;
import ec.gob.sumak.media.domain.MediaStatus;
import ec.gob.sumak.media.domain.ResourceKind;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CreateUploadIntentServiceTest {
  private final InMemoryMedia store = new InMemoryMedia();
  private final FakeStorage storage = new FakeStorage();
  private final CreateUploadIntentService service =
      new CreateUploadIntentService(
          store,
          store,
          storage,
          new DirectUnitOfWork(),
          Fixtures.CLOCK,
          UploadPolicy.parse(Fixtures.LIMITS),
          Duration.ofSeconds(300));

  private static CreateUploadIntentCommand command(UUID id, long size) {
    return new CreateUploadIntentCommand(
        ResourceKind.INCIDENT, "image/jpeg", size, Fixtures.SHA, id);
  }

  @Test
  void createsAPendingMediaAnIssuedIntentAndAnOpaqueTarget() {
    var caller = Fixtures.incidentOperator();
    var result = service.create(command(UUID.randomUUID(), 1024), caller);

    var media = store.media.get(result.mediaId());
    var intent = store.intents.get(result.intentId());
    assertThat(media.status()).isEqualTo(MediaStatus.PENDING);
    assertThat(media.ownerRef()).isEqualTo(caller.accountRef());
    assertThat(media.objectKey())
        .startsWith("incident/")
        .doesNotContain(caller.accountRef().toString());
    assertThat(intent.status()).isEqualTo(IntentStatus.ISSUED);
    assertThat(intent.expiresAt()).isEqualTo(Fixtures.NOW.plusSeconds(300));
    assertThat(result.expiresAt()).isEqualTo(intent.expiresAt());
    assertThat(result.target().value()).isEqualTo("fake-target-1");
    assertThat(storage.issued)
        .singleElement()
        .satisfies(
            spec -> {
              assertThat(spec.objectKey()).isEqualTo(media.objectKey());
              assertThat(spec.sizeBytes()).isEqualTo(1024);
            });
  }

  @Test
  void theTargetIsNeverPrintedByToString() {
    var result = service.create(command(UUID.randomUUID(), 1), Fixtures.incidentOperator());
    assertThat(result.toString()).doesNotContain("fake-target");
    assertThat(result.target().toString()).doesNotContain("fake-target");
  }

  @Test
  void aReplayReturnsTheSameIntentWithAFreshTarget() {
    var caller = Fixtures.incidentOperator();
    var id = UUID.randomUUID();
    var first = service.create(command(id, 1024), caller);
    var replay = service.create(command(id, 1024), caller);

    assertThat(replay.intentId()).isEqualTo(first.intentId());
    assertThat(replay.mediaId()).isEqualTo(first.mediaId());
    assertThat(replay.target().value()).isEqualTo("fake-target-2");
    assertThat(store.media).hasSize(1);
  }

  @Test
  void theSameCommandWithOtherContentIsAConflict() {
    var caller = Fixtures.incidentOperator();
    var id = UUID.randomUUID();
    service.create(command(id, 1024), caller);
    assertThatThrownBy(() -> service.create(command(id, 2048), caller))
        .isInstanceOf(IdempotencyConflictException.class);
  }

  @Test
  void theSameCommandIdFromAnotherCallerIsAnotherCommand() {
    var id = UUID.randomUUID();
    var first = service.create(command(id, 1024), Fixtures.incidentOperator());
    var second = service.create(command(id, 1024), Fixtures.incidentOperator());
    assertThat(second.intentId()).isNotEqualTo(first.intentId());
  }

  @Test
  void refusesOverLimitContentWithoutWritingAnything() {
    assertThatThrownBy(
            () ->
                service.create(
                    command(UUID.randomUUID(), 5L * 1024 * 1024 + 1), Fixtures.incidentOperator()))
        .isInstanceOf(UploadNotAllowedException.class);
    assertThat(store.media).isEmpty();
    assertThat(storage.issued).isEmpty();
  }

  @Test
  void refusesACallerWithoutTheRoleOfTheKind() {
    var worksAdmin = Fixtures.caller(InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR);
    assertThatThrownBy(() -> service.create(command(UUID.randomUUID(), 10), worksAdmin))
        .isInstanceOf(CallerRejectedException.class);
    assertThat(store.media).isEmpty();
  }

  @Test
  void superAdministratorMayUploadAnyKind() {
    var admin = Fixtures.caller(InstitutionalRole.SUPER_ADMINISTRATOR);
    var result = service.create(command(UUID.randomUUID(), 10), admin);
    assertThat(store.media).containsKey(result.mediaId());
  }

  @Test
  void aReplayOfAnExpiredIntentIsRefused() {
    var later =
        new CreateUploadIntentService(
            store,
            store,
            storage,
            new DirectUnitOfWork(),
            java.time.Clock.offset(Fixtures.CLOCK, Duration.ofMinutes(10)),
            UploadPolicy.parse(Fixtures.LIMITS),
            Duration.ofSeconds(300));
    var caller = Fixtures.incidentOperator();
    var id = UUID.randomUUID();
    service.create(command(id, 1024), caller);
    assertThatThrownBy(() -> later.create(command(id, 1024), caller))
        .isInstanceOf(IntentNotActiveException.class);
  }

  @Test
  void aStorageFailureAfterTheCommitKeepsTheIntentForAReplay() {
    var caller = Fixtures.incidentOperator();
    var id = UUID.randomUUID();
    storage.down = true;
    assertThatThrownBy(() -> service.create(command(id, 1024), caller))
        .isInstanceOf(StorageUnavailableException.class);
    storage.down = false;
    var replay = service.create(command(id, 1024), caller);
    assertThat(store.intents).containsKey(replay.intentId()).hasSize(1);
  }
}
