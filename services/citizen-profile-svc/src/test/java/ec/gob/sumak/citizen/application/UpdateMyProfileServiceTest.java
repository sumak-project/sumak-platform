package ec.gob.sumak.citizen.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.citizen.application.port.StaleProfileException;
import ec.gob.sumak.citizen.domain.CitizenProfile;
import ec.gob.sumak.citizen.domain.ProfileStatus;
import ec.gob.sumak.citizen.logging.LogCapture;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class UpdateMyProfileServiceTest {
  private static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");

  private final InMemoryStores stores = new InMemoryStores();
  private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
  private final UpdateMyProfileService service =
      new UpdateMyProfileService(
          stores, stores, stores, new ProfileEventRecorder(stores, clock, "dev"), clock);
  private final UUID account = UUID.randomUUID();
  private final UUID parish = UUID.randomUUID();

  @BeforeEach
  void profile() {
    stores.insert(
        CitizenProfile.register(UUID.randomUUID(), account, ProfileStatus.ACTIVE, 1, NOW));
  }

  private UpdateMyProfileUseCase.Command command(
      UUID commandId, long expected, UUID parishRef, String language) {
    return new UpdateMyProfileUseCase.Command(account, commandId, expected, parishRef, language);
  }

  @Test
  void happyPathChangesTheProfileAndWritesOneEventWithFieldCodesOnly() {
    var result = service.update(command(UUID.randomUUID(), 1, parish, "qu"));

    assertThat(result.version()).isEqualTo(2);
    assertThat(result.changed()).isTrue();
    var stored = stores.profiles.get(account);
    assertThat(stored.parishRef()).isEqualTo(parish);
    assertThat(stored.language()).isEqualTo("qu");
    assertThat(stores.outbox).hasSize(1);
    var event = stores.outbox.get(0);
    assertThat(event.eventType()).isEqualTo(ProfileEventRecorder.UPDATED_EVENT);
    assertThat(event.aggregateVersion()).isEqualTo(2);
    assertThat(event.envelope())
        .contains("\"changedFieldCodes\":[\"language\",\"parishRef\"]")
        .doesNotContain(parish.toString())
        .doesNotContain("\"qu\"");
    assertThat(stores.commands).hasSize(1);
  }

  @Test
  void staleExpectedVersionIsRefusedWithoutAnyEffect() {
    assertThatThrownBy(() -> service.update(command(UUID.randomUUID(), 5, parish, "en")))
        .isInstanceOf(StaleProfileException.class);

    assertThat(stores.profiles.get(account).rowVersion()).isEqualTo(1);
    assertThat(stores.outbox).isEmpty();
    assertThat(stores.commands).isEmpty();
  }

  @Test
  void replayOfTheSameCommandReturnsTheStoredResultWithoutASecondEvent() {
    var id = UUID.randomUUID();
    var first = service.update(command(id, 1, parish, "en"));

    // expectedVersion is now stale for a fresh command, but the replay must still succeed.
    var replay = service.update(command(id, 1, parish, "en"));

    assertThat(replay).isEqualTo(first);
    assertThat(stores.profiles.get(account).rowVersion()).isEqualTo(2);
    assertThat(stores.outbox).hasSize(1);
    assertThat(stores.commands).hasSize(1);
  }

  @Test
  void sameCommandIdWithOtherContentIsAnIdempotencyConflict() {
    var id = UUID.randomUUID();
    service.update(command(id, 1, parish, "en"));

    assertThatThrownBy(() -> service.update(command(id, 1, parish, "qu")))
        .isInstanceOf(IdempotencyConflictException.class);

    assertThat(stores.profiles.get(account).language()).isEqualTo("en");
    assertThat(stores.outbox).hasSize(1);
  }

  @Test
  void suspendedProfileIsRefused() {
    stores.profiles.put(
        account,
        stores.profiles.get(account).applyIdentityVersion(ProfileStatus.SUSPENDED, 2, NOW));

    assertThatThrownBy(() -> service.update(command(UUID.randomUUID(), 2, parish, "en")))
        .isInstanceOf(ProfileSuspendedException.class);

    assertThat(stores.outbox).isEmpty();
    assertThat(stores.commands).isEmpty();
  }

  @Test
  void unknownAccountIsNotFound() {
    var other =
        new UpdateMyProfileUseCase.Command(UUID.randomUUID(), UUID.randomUUID(), 1, parish, "en");
    assertThatThrownBy(() -> service.update(other)).isInstanceOf(ProfileNotFoundException.class);
  }

  @Test
  void unsupportedLanguageIsInvalidAndLeavesNoTrace() {
    assertThatThrownBy(() -> service.update(command(UUID.randomUUID(), 1, null, "fr")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(stores.commands).isEmpty();
    assertThat(stores.outbox).isEmpty();
  }

  @Test
  void noOpWritesNoEventKeepsTheVersionButRecordsIdempotency() {
    var id = UUID.randomUUID();
    var result = service.update(command(id, 1, null, "es"));

    assertThat(result.changed()).isFalse();
    assertThat(result.version()).isEqualTo(1);
    assertThat(stores.outbox).isEmpty();
    assertThat(stores.commands).containsKey(InMemoryStores.key(id, account, "update_my_profile"));
    assertThat(service.update(command(id, 1, null, "es"))).isEqualTo(result);
  }

  @Test
  void outboxFailureRollsBackTheProfileAndTheIdempotencyRecord() {
    stores.outboxFailure = new IllegalStateException("outbox down");

    assertThatThrownBy(() -> service.update(command(UUID.randomUUID(), 1, parish, "en")))
        .isInstanceOf(IllegalStateException.class);

    assertThat(stores.profiles.get(account).rowVersion()).isEqualTo(1);
    assertThat(stores.profiles.get(account).parishRef()).isNull();
    assertThat(stores.outbox).isEmpty();
    assertThat(stores.commands).isEmpty();
  }

  @Test
  void logsCarryOperationAndOutcomeButNoValuesOrReferences() {
    try (var logs = new LogCapture()) {
      service.update(command(UUID.randomUUID(), 1, parish, "qu"));
      assertThatThrownBy(() -> service.update(command(UUID.randomUUID(), 1, parish, "en")))
          .isInstanceOf(StaleProfileException.class);

      assertThat(logs.output())
          .contains("update_my_profile")
          .contains("\"level\":\"INFO\"")
          .contains("\"level\":\"WARN\"")
          .doesNotContain(parish.toString())
          .doesNotContain(account.toString())
          .doesNotContain("\"qu\"");
    }
  }
}
