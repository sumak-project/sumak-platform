package ec.gob.sumak.citizen.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.citizen.application.IdempotencyConflictException;
import ec.gob.sumak.citizen.application.UpdateMyConsentService;
import ec.gob.sumak.citizen.application.UpdateMyConsentUseCase;
import ec.gob.sumak.citizen.application.port.ProfileStoreException;
import ec.gob.sumak.citizen.domain.CitizenProfile;
import ec.gob.sumak.citizen.domain.ConsentDecision;
import ec.gob.sumak.citizen.domain.ProfileStatus;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

/** Real PostgreSQL: V4 migration, consent history store and the end-to-end consent command. */
class CitizenConsentIT {
  private static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");
  private static PostgreSQLContainer<?> postgres;
  private static DataSource dataSource;
  private static JdbcTemplate jdbc;
  private static PostgresCitizenStore store;
  private static UpdateMyConsentService service;

  @BeforeAll
  static void start() throws SQLException {
    postgres = new PostgreSQLContainer<>("postgres:16.16-alpine");
    postgres.start();
    CitizenDatabase.bootstrapRoles(postgres);
    CitizenDatabase.migrate(postgres);
    dataSource = CitizenDatabase.runtimeDataSource(postgres);
    jdbc = new JdbcTemplate(dataSource);
    store = new PostgresCitizenStore(jdbc);
    service =
        new UpdateMyConsentService(
            CitizenTestWiring.unitOfWork(dataSource),
            store,
            store,
            store,
            CitizenTestWiring.profileEventRecorder(dataSource, "dev"),
            Clock.systemUTC());
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  private static CitizenProfile newProfile() {
    var profile =
        CitizenProfile.register(UUID.randomUUID(), UUID.randomUUID(), ProfileStatus.ACTIVE, 1, NOW);
    store.insert(profile);
    return profile;
  }

  private static int count(String sql, Object... args) {
    return jdbc.queryForObject(sql, Integer.class, args);
  }

  private static UpdateMyConsentUseCase.Command command(
      UUID account, UUID commandId, boolean granted) {
    return new UpdateMyConsentUseCase.Command(
        account, commandId, "NOTIFICATIONS", granted, "v1", "MOBILE");
  }

  @Test
  void migrationV4CreatesConsentTableOwnedByTheOwnerRoleWithItsIndex() throws SQLException {
    try (var connection = CitizenDatabase.admin(postgres, CitizenDatabase.DATABASE);
        var statement = connection.createStatement();
        var rows =
            statement.executeQuery(
                "SELECT tableowner FROM pg_tables WHERE tablename = 'citizen_consent'")) {
      assertThat(rows.next()).isTrue();
      assertThat(rows.getString(1)).isEqualTo("citizen_owner");
    }
    assertThat(
            count(
                "SELECT count(*) FROM information_schema.columns WHERE table_name ="
                    + " 'citizen_consent'"))
        .isEqualTo(7);
    assertThat(
            count("SELECT count(*) FROM pg_indexes WHERE indexname = 'ix_citizen_consent_latest'"))
        .isEqualTo(1);
    assertThat(count("SELECT count(*) FROM flyway_schema_history WHERE version = '4'"))
        .isEqualTo(1);
  }

  @Test
  void appendThenLatestReturnsTheNewestDecisionPerPurpose() {
    var profile = newProfile();
    var older =
        new ConsentDecision(
            UUID.randomUUID(), profile.id(), "NOTIFICATIONS", "v1", true, NOW, "MOBILE");
    var newer =
        new ConsentDecision(
            UUID.randomUUID(),
            profile.id(),
            "NOTIFICATIONS",
            "v1",
            false,
            NOW.plusSeconds(5),
            "WEB");
    assertThat(store.latest(profile.id(), "NOTIFICATIONS")).isEmpty();

    store.append(older);
    store.append(newer);

    assertThat(store.latest(profile.id(), "NOTIFICATIONS")).contains(newer);
    assertThat(store.latest(profile.id(), "MARKETING")).isEmpty();
    assertThat(store.latest(UUID.randomUUID(), "NOTIFICATIONS")).isEmpty();
  }

  @Test
  void consentOfAnUnknownCitizenIsRejectedByTheForeignKey() {
    var orphan =
        new ConsentDecision(
            UUID.randomUUID(), UUID.randomUUID(), "NOTIFICATIONS", "v1", true, NOW, "WEB");
    assertThatThrownBy(() -> store.append(orphan)).isInstanceOf(ProfileStoreException.class);
  }

  @Test
  void idempotencyEntryKeepsTheResourceRef() {
    var account = UUID.randomUUID();
    var command = UUID.randomUUID();
    var resource = UUID.randomUUID();

    store.register(command, account, "update_my_consent", "c".repeat(64), resource, 2, true);

    assertThat(store.find(command, account, "update_my_consent").orElseThrow().resourceRef())
        .isEqualTo(resource);
  }

  @Test
  void grantReplayRepeatAndRevokeThroughPostgres() {
    var profile = newProfile();
    var account = profile.accountRef();
    var id = UUID.randomUUID();

    var first = service.update(command(account, id, true));
    var replay = service.update(command(account, id, true));
    var repeat = service.update(command(account, UUID.randomUUID(), true));
    var revoked = service.update(command(account, UUID.randomUUID(), false));

    assertThat(first.changed()).isTrue();
    assertThat(first.version()).isEqualTo(2);
    assertThat(replay).isEqualTo(first);
    assertThat(repeat.changed()).isFalse();
    assertThat(repeat.consentRef()).isEqualTo(first.consentRef());
    assertThat(revoked.changed()).isTrue();
    assertThat(revoked.version()).isEqualTo(3);
    assertThat(count("SELECT count(*) FROM citizen_consent WHERE citizen_id = ?", profile.id()))
        .isEqualTo(2);
    assertThat(
            count(
                "SELECT count(*) FROM outbox_event WHERE aggregate_ref = ? AND event_type ="
                    + " 'ConsentChanged'",
                account))
        .isEqualTo(2);
    assertThat(store.findByAccountRef(account).orElseThrow().rowVersion()).isEqualTo(3);
    assertThat(store.latest(profile.id(), "NOTIFICATIONS").orElseThrow().granted()).isFalse();
    assertThatThrownBy(() -> service.update(command(account, id, false)))
        .isInstanceOf(IdempotencyConflictException.class);
  }
}
