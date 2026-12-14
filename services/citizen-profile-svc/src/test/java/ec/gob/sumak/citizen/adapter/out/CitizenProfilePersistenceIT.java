package ec.gob.sumak.citizen.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.citizen.application.ApplyIdentityLinkedService;
import ec.gob.sumak.citizen.application.ApplyOutcome;
import ec.gob.sumak.citizen.application.EventIntegrityException;
import ec.gob.sumak.citizen.application.IdentityLinkedEvent;
import ec.gob.sumak.citizen.application.ProfileEventRecorder;
import ec.gob.sumak.citizen.application.ProfileNotFoundException;
import ec.gob.sumak.citizen.application.ProfileQueryService;
import ec.gob.sumak.citizen.domain.ProfileStatus;
import ec.gob.sumak.resilience.Idempotency;
import ec.gob.sumak.resilience.ResiliencePipeline;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Real PostgreSQL: migrations on an empty database, role isolation and the idempotent consumer
 * through the production adapters, built here the way the Spring configuration builds them.
 */
class CitizenProfilePersistenceIT {
  private static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");
  private static PostgreSQLContainer<?> postgres;
  private static PostgresCitizenStore store;
  private static ApplyIdentityLinkedService consumer;
  private static ProfileQueryService queries;

  @BeforeAll
  static void start() throws SQLException {
    postgres = new PostgreSQLContainer<>("postgres:16.16-alpine");
    postgres.start();
    CitizenDatabase.bootstrapRoles(postgres);
    CitizenDatabase.migrate(postgres);
    var dataSource = CitizenDatabase.runtimeDataSource(postgres);
    store = new PostgresCitizenStore(new JdbcTemplate(dataSource));
    var unitOfWork =
        new TransactionalUnitOfWork(
            new TransactionTemplate(new DataSourceTransactionManager(dataSource)));
    consumer =
        new ApplyIdentityLinkedService(
            unitOfWork,
            store,
            store,
            Clock.fixed(NOW, java.time.ZoneOffset.UTC),
            new ProfileEventRecorder(
                new PostgresOutboxStore(new JdbcTemplate(dataSource)),
                Clock.fixed(NOW, java.time.ZoneOffset.UTC),
                "dev"));
    queries =
        new ProfileQueryService(
            store,
            ResiliencePipeline.builder("citizen-profile-read-it", Idempotency.IDEMPOTENT)
                .timeout(Duration.ofSeconds(5))
                .build());
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  private static IdentityLinkedEvent event(UUID id, UUID account, String status, long version) {
    return IdentityLinkedEvent.of(id, account, "CITIZEN", status, version, NOW);
  }

  private static int count(String table, String where, Object... args) {
    return new JdbcTemplate(CitizenDatabase.runtimeDataSource(postgres))
        .queryForObject("SELECT count(*) FROM " + table + " WHERE " + where, Integer.class, args);
  }

  @Test
  void migrationCreatesTablesOwnedByTheOwnerRole() throws SQLException {
    try (var connection = CitizenDatabase.admin(postgres, CitizenDatabase.DATABASE);
        var statement = connection.createStatement();
        var rows =
            statement.executeQuery(
                "SELECT tablename FROM pg_tables WHERE schemaname='public' AND tableowner ="
                    + " 'citizen_owner' ORDER BY 1")) {
      var tables = new ArrayList<String>();
      while (rows.next()) {
        tables.add(rows.getString(1));
      }
      assertThat(tables).contains("citizen_profile", "processed_event", "flyway_schema_history");
    }
  }

  @Test
  void runtimeRoleHasNoDdlAndNoAccessToAnotherServiceDatabase() throws SQLException {
    try (var connection = CitizenDatabase.asRuntime(postgres);
        var statement = connection.createStatement()) {
      assertThatThrownBy(() -> statement.execute("CREATE TABLE intruder (id int)"))
          .isInstanceOf(SQLException.class);
      assertThatThrownBy(() -> statement.execute("DROP TABLE citizen_profile"))
          .isInstanceOf(SQLException.class);
    }
    assertThatThrownBy(() -> CitizenDatabase.asRuntimeOn(postgres, CitizenDatabase.OTHER_DATABASE))
        .isInstanceOf(SQLException.class);
  }

  @Test
  void consumingOneEventCreatesExactlyOnePendingProfileThatCanBeRead() {
    var account = UUID.randomUUID();

    var outcome = consumer.apply(event(UUID.randomUUID(), account, "PENDING", 1));

    assertThat(outcome).isEqualTo(ApplyOutcome.APPLIED);
    assertThat(count("citizen_profile", "account_ref = ?", account)).isEqualTo(1);
    var profile = queries.myProfile(account);
    assertThat(profile.status()).isEqualTo(ProfileStatus.PENDING);
    assertThat(profile.accountRef()).isEqualTo(account);
  }

  @Test
  void replayLeavesOneProfileAndOneInboxRowAndChangedDigestIsAnIntegrityError() {
    var account = UUID.randomUUID();
    var id = UUID.randomUUID();
    consumer.apply(event(id, account, "PENDING", 1));

    assertThat(consumer.apply(event(id, account, "PENDING", 1))).isEqualTo(ApplyOutcome.DUPLICATE);
    assertThat(count("citizen_profile", "account_ref = ?", account)).isEqualTo(1);
    assertThat(count("processed_event", "event_id = ?", id)).isEqualTo(1);

    assertThatThrownBy(() -> consumer.apply(event(id, account, "ACTIVE", 1)))
        .isInstanceOf(EventIntegrityException.class);
    assertThat(queries.myProfile(account).status()).isEqualTo(ProfileStatus.PENDING);
  }

  @Test
  void versionGapRecordsNothingAndKeepsTheWatermark() {
    var account = UUID.randomUUID();
    consumer.apply(event(UUID.randomUUID(), account, "PENDING", 1));
    var gap = event(UUID.randomUUID(), account, "ACTIVE", 3);

    assertThat(consumer.apply(gap)).isEqualTo(ApplyOutcome.VERSION_GAP);

    assertThat(count("processed_event", "event_id = ?", gap.eventId())).isZero();
    assertThat(count("citizen_profile", "account_ref = ? AND identity_version = 1", account))
        .isEqualTo(1);
    // The missing version arrives: the stream continues in order.
    consumer.apply(event(UUID.randomUUID(), account, "PENDING", 2));
    assertThat(consumer.apply(gap)).isEqualTo(ApplyOutcome.APPLIED);
    assertThat(queries.myProfile(account).status()).isEqualTo(ProfileStatus.ACTIVE);
  }

  @Test
  void concurrentDeliveryOfTheSameEventHasASingleEffect() throws Exception {
    var account = UUID.randomUUID();
    var same = event(UUID.randomUUID(), account, "PENDING", 1);
    int threads = 6;
    var pool = Executors.newFixedThreadPool(threads);
    var start = new CountDownLatch(1);
    List<Future<ApplyOutcome>> results = new ArrayList<>();
    for (int i = 0; i < threads; i++) {
      results.add(
          pool.submit(
              () -> {
                start.await();
                return consumer.apply(same);
              }));
    }
    start.countDown();
    int applied = 0;
    for (var result : results) {
      if (result.get() == ApplyOutcome.APPLIED) {
        applied++;
      }
    }
    pool.shutdownNow();

    assertThat(applied).isEqualTo(1);
    assertThat(count("citizen_profile", "account_ref = ?", account)).isEqualTo(1);
    assertThat(count("processed_event", "event_id = ?", same.eventId())).isEqualTo(1);
  }

  @Test
  void unknownAccountIsNotFound() {
    assertThatThrownBy(() -> queries.myProfile(UUID.randomUUID()))
        .isInstanceOf(ProfileNotFoundException.class);
  }

  @Test
  void profileTableStoresNoCedulaOrContactColumn() throws SQLException {
    try (var connection = CitizenDatabase.admin(postgres, CitizenDatabase.DATABASE);
        var statement = connection.createStatement();
        var rows =
            statement.executeQuery(
                "SELECT column_name FROM information_schema.columns WHERE table_name ="
                    + " 'citizen_profile'")) {
      var columns = new ArrayList<String>();
      while (rows.next()) {
        columns.add(rows.getString(1));
      }
      assertThat(columns)
          .noneMatch(c -> c.contains("cedula") || c.contains("document") || c.contains("email"))
          .noneMatch(c -> c.contains("phone") || c.contains("birth"));
    }
  }
}
