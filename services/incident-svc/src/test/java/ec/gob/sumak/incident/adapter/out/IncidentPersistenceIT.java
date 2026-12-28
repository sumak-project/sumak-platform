package ec.gob.sumak.incident.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.incident.application.IncidentQueryService;
import ec.gob.sumak.incident.application.LocationResult;
import ec.gob.sumak.incident.application.LocationResultService;
import ec.gob.sumak.incident.application.ReportIncidentCommand;
import ec.gob.sumak.incident.application.ReportIncidentService;
import ec.gob.sumak.incident.application.port.IncidentStoreException;
import ec.gob.sumak.incident.domain.GeoPoint;
import ec.gob.sumak.incident.domain.Incident;
import ec.gob.sumak.incident.domain.IncidentStatus;
import ec.gob.sumak.messaging.JdbcInbox;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/** PostGIS, Flyway, role isolation, idempotency, inbox and outbox with synthetic data. */
@Testcontainers
class IncidentPersistenceIT {
  private static final String PASSWORD = "synthetic-incident";

  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          DockerImageName.parse("postgis/postgis:16-3.5-alpine")
              .asCompatibleSubstituteFor("postgres"));

  private static JdbcTemplate jdbc;
  private static ReportIncidentService reports;
  private static IncidentQueryService queries;
  private static LocationResultService results;
  private static PostgresIncidentStore store;
  private static PostgresOutboxStore outbox;

  private static String url(String database) {
    return "jdbc:postgresql://"
        + POSTGRES.getHost()
        + ":"
        + POSTGRES.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT)
        + "/"
        + database;
  }

  private static void admin(String database, String... statements) throws SQLException {
    try (var connection =
            DriverManager.getConnection(
                url(database), POSTGRES.getUsername(), POSTGRES.getPassword());
        var statement = connection.createStatement()) {
      for (String sql : statements) {
        statement.execute(sql);
      }
    }
  }

  @BeforeAll
  static void migrate() throws SQLException {
    admin(
        "postgres",
        "CREATE ROLE incident_owner NOLOGIN",
        "CREATE ROLE incident_migration LOGIN PASSWORD '" + PASSWORD + "' NOINHERIT",
        "CREATE ROLE incident_runtime LOGIN PASSWORD '" + PASSWORD + "' NOINHERIT",
        "GRANT incident_owner TO incident_migration",
        "CREATE DATABASE sumak_incident_write OWNER incident_owner",
        "REVOKE CONNECT, TEMPORARY ON DATABASE sumak_incident_write FROM PUBLIC",
        "GRANT CONNECT ON DATABASE sumak_incident_write TO incident_migration, incident_runtime");
    admin(
        "sumak_incident_write",
        "CREATE EXTENSION IF NOT EXISTS postgis",
        "ALTER DEFAULT PRIVILEGES FOR ROLE incident_owner IN SCHEMA public GRANT SELECT, INSERT,"
            + " UPDATE, DELETE ON TABLES TO incident_runtime",
        "GRANT USAGE, CREATE ON SCHEMA public TO incident_owner");
    var flyway =
        Flyway.configure()
            .dataSource(url("sumak_incident_write"), "incident_migration", PASSWORD)
            .initSql("SET ROLE incident_owner")
            // The extension already put its own table in the schema.
            .baselineOnMigrate(true)
            .baselineVersion("0")
            .locations("classpath:db/migration")
            .load();
    assertThat(flyway.migrate().success).isTrue();
    assertThat(flyway.migrate().migrationsExecuted).isZero();

    var dataSource =
        new DriverManagerDataSource(url("sumak_incident_write"), "incident_runtime", PASSWORD);
    jdbc = new JdbcTemplate(dataSource);
    store = new PostgresIncidentStore(jdbc);
    outbox = new PostgresOutboxStore(jdbc);
    var work =
        new TransactionalUnitOfWork(
            new TransactionTemplate(new DataSourceTransactionManager(dataSource)));
    var inbox = new JdbcInbox(jdbc, IncidentStoreException::new);
    reports = new ReportIncidentService(work, store, store, outbox, Clock.systemUTC());
    queries = new IncidentQueryService(store);
    results = new LocationResultService(work, inbox::register, store, outbox, Clock.systemUTC());
  }

  @BeforeEach
  void clean() {
    jdbc.update("DELETE FROM outbox_event");
  }

  private static ReportIncidentCommand command(UUID account, UUID operation, UUID commandId) {
    return new ReportIncidentCommand(
        account,
        "ROAD",
        "synthetic summary",
        "synthetic description",
        new GeoPoint(-0.25, -79.17, 8.5),
        null,
        operation,
        commandId,
        java.util.List.of());
  }

  private static Incident report(UUID account) {
    return reports.report(command(account, UUID.randomUUID(), UUID.randomUUID()));
  }

  private static long count(String sql, Object... arguments) {
    return jdbc.queryForObject(sql, Long.class, arguments);
  }

  @Test
  void reportIsStoredWithItsPointAndReadOnlyByTheOwner() {
    var account = UUID.randomUUID();
    var incident = report(account);

    assertThat(queries.get(account, incident.id())).isEqualTo(incident);
    assertThat(store.findOwned(UUID.randomUUID(), incident.id())).isEmpty();
    assertThat(
            jdbc.queryForObject(
                "SELECT ST_X(geom) FROM incident WHERE id = ?", Double.class, incident.id()))
        .isEqualTo(-79.17);
    assertThat(
            count(
                "SELECT count(*) FROM incident_status_history WHERE incident_id = ?",
                incident.id()))
        .isEqualTo(1);
    assertThatThrownBy(() -> jdbc.execute("CREATE TABLE forbidden (id int)"))
        .rootCause()
        .isInstanceOf(SQLException.class);
  }

  @Test
  void mediaReferencesArePersistedInOrderWithoutCrossServiceKeys() {
    var account = UUID.randomUUID();
    var media = java.util.List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    var base = command(account, UUID.randomUUID(), UUID.randomUUID());
    var incident =
        reports.report(
            new ReportIncidentCommand(
                account,
                base.category(),
                base.summary(),
                base.description(),
                base.location(),
                null,
                base.clientOperationId(),
                base.commandId(),
                media));

    assertThat(queries.get(account, incident.id()).mediaIds()).containsExactlyElementsOf(media);
    assertThat(queries.myIncidents(account, 10, "").items().get(0).mediaIds())
        .containsExactlyElementsOf(media);
    assertThat(count("SELECT count(*) FROM incident_media WHERE incident_id = ?", incident.id()))
        .isEqualTo(3);
    assertThat(
            count(
                "SELECT count(*) FROM information_schema.table_constraints WHERE table_name ="
                    + " 'incident_media' AND constraint_type = 'FOREIGN KEY'"))
        .isEqualTo(1);
  }

  @Test
  void concurrentRetriesCreateOneIncidentAndOneFact() {
    var command = command(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    var first = CompletableFuture.supplyAsync(() -> reports.report(command));
    var second = CompletableFuture.supplyAsync(() -> reports.report(command));

    assertThat(first.join()).isEqualTo(second.join());
    assertThat(count("SELECT count(*) FROM outbox_event")).isEqualTo(1);
  }

  @Test
  void pagesFollowTheKeysetOrder() {
    var account = UUID.randomUUID();
    for (int i = 0; i < 3; i++) {
      report(account);
    }
    var seen = new ArrayList<UUID>();
    var first = queries.myIncidents(account, 2, "");
    var second = queries.myIncidents(account, 2, first.nextCursor());
    first.items().forEach(item -> seen.add(item.id()));
    second.items().forEach(item -> seen.add(item.id()));

    assertThat(seen).hasSize(3).doesNotHaveDuplicates();
    assertThat(second.nextCursor()).isEmpty();
  }

  @Test
  void deliveredReportRowIsDeletedAndTheDecisionFollowsIt() {
    var account = UUID.randomUUID();
    var incident = report(account);
    var result =
        new LocationResult(
            UUID.randomUUID(),
            LocationResult.VALIDATED,
            incident.id(),
            1,
            UUID.randomUUID(),
            null,
            "a".repeat(64));

    assertThat(results.apply(result)).isEqualTo(LocationResultService.Outcome.APPLIED);
    assertThat(results.apply(result)).isEqualTo(LocationResultService.Outcome.DUPLICATE);
    assertThat(queries.get(account, incident.id()).status()).isEqualTo(IncidentStatus.PENDING);

    var now = Instant.now();
    var first = outbox.lease(10, now, now.plus(Duration.ofMinutes(1)));
    assertThat(first).extracting("eventType").containsExactly("IncidentReported");
    outbox.markPublished(first.get(0), now);
    assertThat(count("SELECT count(*) FROM outbox_event WHERE event_type = 'IncidentReported'"))
        .isZero();

    var next = outbox.lease(10, now, now.plus(Duration.ofMinutes(1)));
    assertThat(next).extracting("eventType").containsExactly("IncidentStatusChanged");
    outbox.markPublished(next.get(0), now);
    assertThat(count("SELECT count(*) FROM outbox_event WHERE state = 'PUBLISHED'")).isEqualTo(1);
  }

  @Test
  void unknownIncidentLeavesNoInboxRecord() {
    var result =
        new LocationResult(
            UUID.randomUUID(),
            LocationResult.VALIDATED,
            UUID.randomUUID(),
            1,
            UUID.randomUUID(),
            null,
            "a".repeat(64));

    assertThatThrownBy(() -> results.apply(result)).hasMessage("event cannot be applied");
    assertThat(count("SELECT count(*) FROM inbox_event WHERE event_id = ?", result.eventId()))
        .isZero();
  }
}
