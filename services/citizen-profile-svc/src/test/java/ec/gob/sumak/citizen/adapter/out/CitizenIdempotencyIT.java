package ec.gob.sumak.citizen.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.citizen.application.IdempotencyConflictException;
import ec.gob.sumak.citizen.application.UpdateMyProfileService;
import ec.gob.sumak.citizen.application.UpdateMyProfileUseCase;
import ec.gob.sumak.citizen.application.port.StaleProfileException;
import ec.gob.sumak.citizen.domain.CitizenProfile;
import ec.gob.sumak.citizen.domain.ProfileStatus;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

/** Real PostgreSQL: V3 migration, parish/language persistence and idempotent profile updates. */
class CitizenIdempotencyIT {
  private static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");
  private static PostgreSQLContainer<?> postgres;
  private static DataSource dataSource;
  private static JdbcTemplate jdbc;
  private static PostgresCitizenStore store;
  private static UpdateMyProfileService service;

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
        new UpdateMyProfileService(
            CitizenTestWiring.unitOfWork(dataSource),
            store,
            store,
            CitizenTestWiring.profileEventRecorder(dataSource, "dev"),
            Clock.fixed(NOW, java.time.ZoneOffset.UTC));
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  private static UUID newProfile() {
    var account = UUID.randomUUID();
    store.insert(CitizenProfile.register(UUID.randomUUID(), account, ProfileStatus.ACTIVE, 1, NOW));
    return account;
  }

  private static int count(String sql, Object... args) {
    return jdbc.queryForObject(sql, Integer.class, args);
  }

  private static UpdateMyProfileUseCase.Command command(
      UUID account, UUID commandId, long expected, UUID parish, String language) {
    return new UpdateMyProfileUseCase.Command(account, commandId, expected, parish, language);
  }

  @Test
  void migrationV3CreatesIdempotencyRecordOwnedByTheOwnerRole() throws SQLException {
    try (var connection = CitizenDatabase.admin(postgres, CitizenDatabase.DATABASE);
        var statement = connection.createStatement();
        var rows =
            statement.executeQuery(
                "SELECT tableowner FROM pg_tables WHERE tablename = 'idempotency_record'")) {
      assertThat(rows.next()).isTrue();
      assertThat(rows.getString(1)).isEqualTo("citizen_owner");
    }
    assertThat(
            count(
                "SELECT count(*) FROM information_schema.columns WHERE table_name ="
                    + " 'idempotency_record'"))
        .isEqualTo(10);
    assertThat(count("SELECT count(*) FROM flyway_schema_history WHERE version = '3'"))
        .isEqualTo(1);
  }

  @Test
  void parishAndLanguageRoundTripThroughTheStore() {
    var account = newProfile();
    var parish = UUID.randomUUID();
    var current = store.findByAccountRef(account).orElseThrow();
    assertThat(current.parishRef()).isNull();
    assertThat(current.language()).isEqualTo("es");

    var next = current.changeDetails(parish, "qu", NOW.plusSeconds(5)).profile();
    store.update(next, current.rowVersion());

    var reread = store.findByAccountRef(account).orElseThrow();
    assertThat(reread.parishRef()).isEqualTo(parish);
    assertThat(reread.language()).isEqualTo("qu");
    assertThat(reread.rowVersion()).isEqualTo(2);
    assertThatThrownBy(() -> store.update(next, current.rowVersion()))
        .isInstanceOf(StaleProfileException.class);
  }

  @Test
  void idempotencyRecordsAreScopedByAccountOperationAndCommand() {
    var account = UUID.randomUUID();
    var command = UUID.randomUUID();
    var resource = UUID.randomUUID();
    assertThat(store.find(command, account, "update_my_profile")).isEmpty();

    store.register(command, account, "update_my_profile", "a".repeat(64), resource, 3, true);

    var entry = store.find(command, account, "update_my_profile").orElseThrow();
    assertThat(entry.requestDigest()).isEqualTo("a".repeat(64));
    assertThat(entry.resultVersion()).isEqualTo(3);
    assertThat(entry.changed()).isTrue();
    assertThat(store.find(command, UUID.randomUUID(), "update_my_profile")).isEmpty();
    assertThat(store.find(command, account, "other_operation")).isEmpty();
    // Another scope may reuse the same command id.
    store.register(
        command, UUID.randomUUID(), "update_my_profile", "b".repeat(64), resource, 1, false);
    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM idempotency_record WHERE command_id = ? AND scope_key = ?",
                String.class,
                command,
                account.toString()))
        .isEqualTo("COMPLETED");
  }

  @Test
  void updateThenReplayHasOneEffectAndOneEventAndOtherContentConflicts() {
    var account = newProfile();
    var id = UUID.randomUUID();
    var parish = UUID.randomUUID();

    var first = service.update(command(account, id, 1, parish, "en"));
    var replay = service.update(command(account, id, 1, parish, "en"));

    assertThat(replay).isEqualTo(first);
    assertThat(first.version()).isEqualTo(2);
    assertThat(
            count(
                "SELECT count(*) FROM outbox_event WHERE aggregate_ref = ? AND event_type ="
                    + " 'CitizenProfileUpdated'",
                account))
        .isEqualTo(1);
    assertThatThrownBy(() -> service.update(command(account, id, 1, parish, "qu")))
        .isInstanceOf(IdempotencyConflictException.class);
    assertThatThrownBy(() -> service.update(command(account, UUID.randomUUID(), 1, parish, "qu")))
        .isInstanceOf(StaleProfileException.class);
  }

  @Test
  void concurrentSameCommandIdProducesASingleEffect() throws Exception {
    var account = newProfile();
    var id = UUID.randomUUID();
    var parish = UUID.randomUUID();
    int threads = 6;
    var pool = Executors.newFixedThreadPool(threads);
    var start = new CountDownLatch(1);
    List<Future<UpdateMyProfileUseCase.Result>> results = new ArrayList<>();
    for (int i = 0; i < threads; i++) {
      results.add(
          pool.submit(
              () -> {
                start.await();
                return service.update(command(account, id, 1, parish, "qu"));
              }));
    }
    start.countDown();
    for (var result : results) {
      var outcome = result.get();
      assertThat(outcome.version()).isEqualTo(2);
      assertThat(outcome.changed()).isTrue();
    }
    pool.shutdownNow();

    assertThat(store.findByAccountRef(account).orElseThrow().rowVersion()).isEqualTo(2);
    assertThat(count("SELECT count(*) FROM idempotency_record WHERE command_id = ?", id))
        .isEqualTo(1);
    assertThat(
            count(
                "SELECT count(*) FROM outbox_event WHERE aggregate_ref = ? AND event_type ="
                    + " 'CitizenProfileUpdated'",
                account))
        .isEqualTo(1);
  }
}
