package ec.gob.sumak.citizen.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.citizen.domain.ProfileStatus;
import ec.gob.sumak.citizen.logging.LogCapture;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ApplyIdentityLinkedServiceTest {
  private static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");

  private final InMemoryStores stores = new InMemoryStores();
  private final ApplyIdentityLinkedService service =
      new ApplyIdentityLinkedService(
          stores,
          stores,
          stores,
          Clock.fixed(NOW, ZoneOffset.UTC),
          new ProfileEventRecorder(stores, Clock.fixed(NOW, ZoneOffset.UTC), "dev"));
  private final UUID account = UUID.randomUUID();

  private IdentityLinkedEvent event(UUID id, String channel, String status, long version) {
    return IdentityLinkedEvent.of(id, account, channel, status, version, NOW);
  }

  @Test
  void firstEventCreatesExactlyOnePendingProfile() {
    var outcome = service.apply(event(UUID.randomUUID(), "CITIZEN", "PENDING", 1));

    assertThat(outcome).isEqualTo(ApplyOutcome.APPLIED);
    assertThat(stores.profiles).hasSize(1);
    var profile = stores.profiles.get(account);
    assertThat(profile.accountRef()).isEqualTo(account);
    assertThat(profile.status()).isEqualTo(ProfileStatus.PENDING);
    assertThat(stores.inbox).hasSize(1);
  }

  @Test
  void replayOfTheSameEventHasNoSecondEffect() {
    var id = UUID.randomUUID();
    service.apply(event(id, "CITIZEN", "PENDING", 1));

    var outcome = service.apply(event(id, "CITIZEN", "PENDING", 1));

    assertThat(outcome).isEqualTo(ApplyOutcome.DUPLICATE);
    assertThat(stores.profiles).hasSize(1);
    assertThat(stores.inbox).hasSize(1);
    assertThat(stores.profiles.get(account).rowVersion()).isEqualTo(1);
  }

  @Test
  void sameEventIdWithDifferentDigestIsAnIntegrityErrorLoggedAtError() {
    var id = UUID.randomUUID();
    service.apply(event(id, "CITIZEN", "PENDING", 1));

    try (var logs = new LogCapture()) {
      assertThatThrownBy(() -> service.apply(event(id, "CITIZEN", "ACTIVE", 1)))
          .isInstanceOf(EventIntegrityException.class);
      assertThat(logs.output()).contains("\"level\":\"ERROR\"").contains("EVENT_INTEGRITY");
    }
    assertThat(stores.profiles.get(account).status()).isEqualTo(ProfileStatus.PENDING);
  }

  @Test
  void versionGapWarnsAndNeverAdvancesTheWatermark() {
    service.apply(event(UUID.randomUUID(), "CITIZEN", "PENDING", 1));
    var gap = event(UUID.randomUUID(), "CITIZEN", "ACTIVE", 3);

    try (var logs = new LogCapture()) {
      assertThat(service.apply(gap)).isEqualTo(ApplyOutcome.VERSION_GAP);
      assertThat(logs.output()).contains("\"level\":\"WARN\"").contains("VERSION_GAP");
    }
    assertThat(stores.profiles.get(account).identityVersion()).isEqualTo(1);
    assertThat(stores.inbox).doesNotContainKey(gap.eventId());
  }

  @Test
  void firstEventOfAnUnknownAccountMustBeVersionOne() {
    assertThat(service.apply(event(UUID.randomUUID(), "CITIZEN", "PENDING", 2)))
        .isEqualTo(ApplyOutcome.VERSION_GAP);
    assertThat(stores.profiles).isEmpty();
  }

  @Test
  void nextVersionUpdatesStatusAndWatermark() {
    service.apply(event(UUID.randomUUID(), "CITIZEN", "PENDING", 1));
    service.apply(event(UUID.randomUUID(), "CITIZEN", "ACTIVE", 2));

    var profile = stores.profiles.get(account);
    assertThat(profile.status()).isEqualTo(ProfileStatus.ACTIVE);
    assertThat(profile.identityVersion()).isEqualTo(2);
    assertThat(stores.inbox).hasSize(2);
  }

  @Test
  void staffChannelCreatesNoCitizenProfileButIsRecorded() {
    var id = UUID.randomUUID();
    assertThat(service.apply(event(id, "STAFF", "ACTIVE", 1)))
        .isEqualTo(ApplyOutcome.IGNORED_CHANNEL);
    assertThat(stores.profiles).isEmpty();
    assertThat(stores.inbox).containsKey(id);
  }

  @Test
  void unknownStatusIsRejectedAndRollsBack() {
    var id = UUID.randomUUID();
    assertThatThrownBy(() -> service.apply(event(id, "CITIZEN", "DELETED", 1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(stores.profiles).isEmpty();
    assertThat(stores.inbox).isEmpty();
  }

  @Test
  void logsCarryEventIdButNeverTheAccountReference() {
    try (var logs = new LogCapture()) {
      service.apply(event(UUID.randomUUID(), "CITIZEN", "PENDING", 1));
      assertThat(logs.output()).contains("\"level\":\"INFO\"").contains("apply_identity_linked");
      assertThat(logs.output()).doesNotContain(account.toString());
    }
  }

  @Test
  void digestDependsOnContent() {
    var id = UUID.randomUUID();
    assertThat(event(id, "CITIZEN", "PENDING", 1).digest())
        .isEqualTo(event(id, "CITIZEN", "PENDING", 1).digest())
        .isNotEqualTo(event(id, "CITIZEN", "ACTIVE", 1).digest())
        .hasSize(64);
  }

  @Test
  void statusChangeRecordsExactlyOneUpdatedEventWithTheNewRowVersion() {
    service.apply(event(UUID.randomUUID(), "CITIZEN", "PENDING", 1));
    assertThat(stores.outbox).isEmpty();

    service.apply(event(UUID.randomUUID(), "CITIZEN", "ACTIVE", 2));

    assertThat(stores.outbox).hasSize(1);
    var recorded = stores.outbox.getFirst();
    var profile = stores.profiles.get(account);
    assertThat(recorded.eventType()).isEqualTo(ProfileEventRecorder.UPDATED_EVENT);
    assertThat(recorded.aggregateRef()).isEqualTo(profile.id());
    assertThat(recorded.aggregateVersion()).isEqualTo(profile.rowVersion());
    assertThat(recorded.envelope()).contains("\"changedFieldCodes\":[\"status\"]");
  }

  @Test
  void replayAndUnchangedStatusRecordNoEvent() {
    var id = UUID.randomUUID();
    service.apply(event(id, "CITIZEN", "ACTIVE", 1));
    service.apply(event(id, "CITIZEN", "ACTIVE", 1));
    service.apply(event(UUID.randomUUID(), "CITIZEN", "ACTIVE", 2));

    assertThat(stores.outbox).isEmpty();
  }

  @Test
  void aFailingOutboxWriteRollsBackTheProfileChange() {
    service.apply(event(UUID.randomUUID(), "CITIZEN", "PENDING", 1));
    stores.outboxFailure = new IllegalStateException("outbox down");

    assertThatThrownBy(() -> service.apply(event(UUID.randomUUID(), "CITIZEN", "ACTIVE", 2)))
        .isInstanceOf(IllegalStateException.class);

    assertThat(stores.profiles.get(account).status()).isEqualTo(ProfileStatus.PENDING);
    assertThat(stores.inbox).hasSize(1);
    assertThat(stores.outbox).isEmpty();
  }
}
