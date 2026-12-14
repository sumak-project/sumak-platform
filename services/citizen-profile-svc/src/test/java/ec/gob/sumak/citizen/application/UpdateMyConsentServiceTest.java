package ec.gob.sumak.citizen.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.citizen.domain.CitizenProfile;
import ec.gob.sumak.citizen.domain.ProfileStatus;
import ec.gob.sumak.citizen.logging.LogCapture;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class UpdateMyConsentServiceTest {
  private static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");

  /** Advances one second per reading so decisions have a strict order. */
  private static final class TickingClock extends Clock {
    private Instant current = NOW;

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      current = current.plusSeconds(1);
      return current;
    }
  }

  private final InMemoryStores stores = new InMemoryStores();
  private final Clock clock = new TickingClock();
  private final UpdateMyConsentService service =
      new UpdateMyConsentService(
          stores,
          stores,
          stores,
          stores,
          new ProfileEventRecorder(stores, Clock.fixed(NOW, ZoneOffset.UTC), "dev"),
          clock);
  private final UUID account = UUID.randomUUID();
  private UUID profileId;

  @BeforeEach
  void profile() {
    profileId = UUID.randomUUID();
    stores.insert(CitizenProfile.register(profileId, account, ProfileStatus.ACTIVE, 1, NOW));
  }

  private UpdateMyConsentUseCase.Command command(
      UUID commandId, String purpose, boolean granted, String policy, String channel) {
    return new UpdateMyConsentUseCase.Command(
        account, commandId, purpose, granted, policy, channel);
  }

  private UpdateMyConsentUseCase.Command grant(UUID commandId) {
    return command(commandId, "NOTIFICATIONS", true, "v1", "MOBILE");
  }

  @Test
  void grantCreatesTheDecisionBumpsTheVersionAndWritesOneEvent() {
    var result = service.update(grant(UUID.randomUUID()));

    assertThat(result.changed()).isTrue();
    assertThat(result.version()).isEqualTo(2);
    assertThat(stores.profiles.get(account).rowVersion()).isEqualTo(2);
    assertThat(stores.consents).hasSize(1);
    var stored = stores.consents.get(0);
    assertThat(stored.id()).isEqualTo(result.consentRef());
    assertThat(stored.citizenId()).isEqualTo(profileId);
    assertThat(stored.granted()).isTrue();
    assertThat(stored.purpose()).isEqualTo("NOTIFICATIONS");
    assertThat(stores.outbox).hasSize(1);
    var event = stores.outbox.get(0);
    assertThat(event.eventType()).isEqualTo(ProfileEventRecorder.CONSENT_CHANGED);
    assertThat(event.aggregateVersion()).isEqualTo(2);
    assertThat(event.envelope())
        .contains("\"consentRef\":\"" + result.consentRef() + "\"")
        .contains("\"granted\":true")
        .contains("\"purpose\":\"NOTIFICATIONS\"");
    assertThat(stores.commands).hasSize(1);
  }

  @Test
  void repeatOfTheSameOutcomeWithANewCommandIsANoOp() {
    var first = service.update(grant(UUID.randomUUID()));

    var repeat = service.update(grant(UUID.randomUUID()));

    assertThat(repeat.changed()).isFalse();
    assertThat(repeat.consentRef()).isEqualTo(first.consentRef());
    assertThat(repeat.version()).isEqualTo(first.version());
    assertThat(stores.consents).hasSize(1);
    assertThat(stores.outbox).hasSize(1);
    assertThat(stores.profiles.get(account).rowVersion()).isEqualTo(2);
    assertThat(stores.commands).hasSize(2);
  }

  @Test
  void revokeAfterGrantAppendsASecondDecisionAndEvent() {
    var granted = service.update(grant(UUID.randomUUID()));

    var revoked =
        service.update(command(UUID.randomUUID(), "NOTIFICATIONS", false, "v1", "MOBILE"));

    assertThat(revoked.changed()).isTrue();
    assertThat(revoked.consentRef()).isNotEqualTo(granted.consentRef());
    assertThat(revoked.version()).isEqualTo(3);
    assertThat(stores.consents).hasSize(2);
    assertThat(stores.outbox).hasSize(2);
    assertThat(stores.outbox.get(1).envelope()).contains("\"granted\":false");
    // Granting again is a change because the latest decision is now the revocation.
    assertThat(service.update(grant(UUID.randomUUID())).changed()).isTrue();
    assertThat(stores.consents).hasSize(3);
  }

  @Test
  void newPolicyVersionOrOtherPurposeIsAChange() {
    service.update(grant(UUID.randomUUID()));

    assertThat(
            service
                .update(command(UUID.randomUUID(), "NOTIFICATIONS", true, "v2", "WEB"))
                .changed())
        .isTrue();
    assertThat(service.update(command(UUID.randomUUID(), "MARKETING", true, "v1", "WEB")).changed())
        .isTrue();
    assertThat(stores.consents).hasSize(3);
  }

  @Test
  void replayOfTheSameCommandReturnsTheSameResultWithoutASecondEffect() {
    var id = UUID.randomUUID();
    var first = service.update(grant(id));

    var replay = service.update(grant(id));

    assertThat(replay).isEqualTo(first);
    assertThat(stores.consents).hasSize(1);
    assertThat(stores.outbox).hasSize(1);
    assertThat(stores.profiles.get(account).rowVersion()).isEqualTo(2);
    assertThat(stores.commands).hasSize(1);
  }

  @Test
  void replayOfANoOpReturnsTheStoredNoOpResult() {
    var first = service.update(grant(UUID.randomUUID()));
    var id = UUID.randomUUID();
    var noOp = service.update(grant(id));
    // A later revocation must not change what the earlier command answers.
    service.update(command(UUID.randomUUID(), "NOTIFICATIONS", false, "v1", "MOBILE"));

    var replay = service.update(grant(id));

    assertThat(replay).isEqualTo(noOp);
    assertThat(replay.consentRef()).isEqualTo(first.consentRef());
    assertThat(replay.changed()).isFalse();
  }

  @Test
  void sameCommandIdWithOtherContentIsAnIdempotencyConflict() {
    var id = UUID.randomUUID();
    service.update(grant(id));

    assertThatThrownBy(() -> service.update(command(id, "NOTIFICATIONS", false, "v1", "MOBILE")))
        .isInstanceOf(IdempotencyConflictException.class);
    assertThatThrownBy(() -> service.update(command(id, "NOTIFICATIONS", true, "v1", "WEB")))
        .isInstanceOf(IdempotencyConflictException.class);

    assertThat(stores.consents).hasSize(1);
    assertThat(stores.outbox).hasSize(1);
  }

  @Test
  void unknownAccountIsNotFound() {
    var other =
        new UpdateMyConsentUseCase.Command(
            UUID.randomUUID(), UUID.randomUUID(), "NOTIFICATIONS", true, "v1", "WEB");
    assertThatThrownBy(() -> service.update(other)).isInstanceOf(ProfileNotFoundException.class);
    assertThat(stores.consents).isEmpty();
  }

  @Test
  void invalidPurposePolicyVersionOrChannelIsRejectedWithoutTrace() {
    assertThatThrownBy(
            () -> service.update(command(UUID.randomUUID(), "bad purpose", true, "v1", "WEB")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> service.update(command(UUID.randomUUID(), "NOTIFICATIONS", true, "", "WEB")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> service.update(command(UUID.randomUUID(), "NOTIFICATIONS", true, "v1", "SMS")))
        .isInstanceOf(IllegalArgumentException.class);

    assertThat(stores.consents).isEmpty();
    assertThat(stores.outbox).isEmpty();
    assertThat(stores.commands).isEmpty();
    assertThat(stores.profiles.get(account).rowVersion()).isEqualTo(1);
  }

  @Test
  void revocationIsAllowedOnASuspendedProfile() {
    service.update(grant(UUID.randomUUID()));
    stores.profiles.put(
        account,
        stores.profiles.get(account).applyIdentityVersion(ProfileStatus.SUSPENDED, 2, NOW));

    var revoked =
        service.update(command(UUID.randomUUID(), "NOTIFICATIONS", false, "v1", "MOBILE"));

    assertThat(revoked.changed()).isTrue();
    assertThat(stores.profiles.get(account).status()).isEqualTo(ProfileStatus.SUSPENDED);
    assertThat(stores.consents).hasSize(2);
  }

  @Test
  void outboxFailureRollsBackTheDecisionTheProfileAndTheIdempotencyRecord() {
    stores.outboxFailure = new IllegalStateException("outbox down");

    assertThatThrownBy(() -> service.update(grant(UUID.randomUUID())))
        .isInstanceOf(IllegalStateException.class);

    assertThat(stores.consents).isEmpty();
    assertThat(stores.profiles.get(account).rowVersion()).isEqualTo(1);
    assertThat(stores.outbox).isEmpty();
    assertThat(stores.commands).isEmpty();
  }

  @Test
  void logsCarryOperationAndOutcomeButNoPurposeOrReferences() {
    try (var logs = new LogCapture()) {
      var id = UUID.randomUUID();
      service.update(grant(id));
      service.update(grant(id));
      assertThatThrownBy(() -> service.update(command(id, "NOTIFICATIONS", false, "v1", "WEB")))
          .isInstanceOf(IdempotencyConflictException.class);
      stores.outboxFailure = new IllegalStateException("outbox down");
      assertThatThrownBy(
              () -> service.update(command(UUID.randomUUID(), "MARKETING", true, "v1", "WEB")))
          .isInstanceOf(IllegalStateException.class);

      assertThat(logs.output())
          .contains("update_my_consent")
          .contains("\"level\":\"INFO\"")
          .contains("\"level\":\"WARN\"")
          .contains("\"level\":\"ERROR\"")
          .doesNotContain("NOTIFICATIONS")
          .doesNotContain("MARKETING")
          .doesNotContain(account.toString())
          .doesNotContain(profileId.toString());
    }
  }
}
