package ec.gob.sumak.geo.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.geo.application.IncidentReport;
import ec.gob.sumak.geo.application.ValidateIncidentLocationService;
import ec.gob.sumak.geo.application.ValidateIncidentLocationService.Outcome;
import ec.gob.sumak.geo.application.port.ValidationOutbox;
import ec.gob.sumak.geo.domain.GeoPoint;
import ec.gob.sumak.geo.domain.Parish;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

class GeoPostgresIT {
  private static PostgreSQLContainer<?> postgres;
  private static JdbcTemplate jdbc;
  private static TransactionalUnitOfWork unitOfWork;

  @BeforeAll
  static void start() throws SQLException {
    postgres = GeoDatabase.start();
    var dataSource =
        new DriverManagerDataSource(
            GeoDatabase.url(postgres), GeoDatabase.RUNTIME_USER, GeoDatabase.RUNTIME_PASSWORD);
    jdbc = new JdbcTemplate(dataSource);
    unitOfWork =
        new TransactionalUnitOfWork(
            new TransactionTemplate(new DataSourceTransactionManager(dataSource)));
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  private static ValidateIncidentLocationService service(ValidationOutbox outbox) {
    return new ValidateIncidentLocationService(
        unitOfWork,
        new PostgresEventInbox(jdbc),
        new PostgresTerritoryReader(jdbc),
        outbox,
        new ValidateIncidentLocationService.Rules(Clock.systemUTC(), 100));
  }

  private static IncidentReport report(double latitude, double longitude) {
    return new IncidentReport(
        UUID.randomUUID(),
        UUID.randomUUID(),
        1,
        new GeoPoint(latitude, longitude, 5),
        "a".repeat(64));
  }

  private static int rows(String table, String column, UUID value) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM " + table + " WHERE " + column + " = ?", Integer.class, value);
  }

  @Test
  void seedHasTheFiveSyntheticParishesInOrder() {
    assertThat(new PostgresTerritoryReader(jdbc).activeParishes())
        .extracting(Parish::code)
        .containsExactly(
            "SYN-PARISH-01", "SYN-PARISH-02", "SYN-PARISH-03", "SYN-PARISH-04", "SYN-PARISH-05");
  }

  @Test
  void spatialRuleUsesLongitudeThenLatitudeAndCoversTheBoundary() {
    var territory = new PostgresTerritoryReader(jdbc);

    assertThat(territory.parishCovering(new GeoPoint(0.05, -78.305, 1)))
        .map(Parish::code)
        .contains("SYN-PARISH-01");
    // Shared edge of parishes 1 and 2: the lowest code wins.
    assertThat(territory.parishCovering(new GeoPoint(0.05, -78.29, 1)))
        .map(Parish::code)
        .contains("SYN-PARISH-01");
    assertThat(territory.parishCovering(new GeoPoint(-0.02, -78.18, 1)))
        .map(Parish::code)
        .contains("SYN-PARISH-05");
    assertThat(territory.parishCovering(new GeoPoint(1.5, -78.2, 1))).isEmpty();
  }

  @Test
  void redeliveryWritesOneResultAndOneInboxRow() {
    var service = service(new PostgresOutboxStore(jdbc));
    var report = report(0.05, -78.28);

    assertThat(service.validate(report)).isEqualTo(Outcome.VALIDATED);
    assertThat(service.validate(report)).isEqualTo(Outcome.DUPLICATE);
    assertThat(rows("outbox_event", "aggregate_ref", report.incidentRef())).isEqualTo(1);
    assertThat(rows("inbox_event", "event_id", report.eventId())).isEqualTo(1);
  }

  @Test
  void resultIsLeasedOnceAndMarkedPublished() {
    var outbox = new PostgresOutboxStore(jdbc);
    var report = report(2, 2);
    assertThat(service(outbox).validate(report)).isEqualTo(Outcome.REJECTED);
    var now = Instant.now();

    var leased = outbox.lease(100, now, now.plusSeconds(60));

    assertThat(leased).anyMatch(message -> message.key().equals(report.incidentRef()));
    assertThat(outbox.lease(100, now, now.plusSeconds(60))).isEmpty();
    leased.forEach(message -> outbox.markPublished(message, now));
    assertThat(
            jdbc.queryForObject(
                "SELECT state FROM outbox_event WHERE aggregate_ref = ?",
                String.class,
                report.incidentRef()))
        .isEqualTo("PUBLISHED");
  }

  @Test
  void outboxFailureRollsBackTheInbox() {
    var report = report(0.05, -78.28);
    var broken =
        service(
            event -> {
              throw new IllegalStateException("boom");
            });

    assertThatThrownBy(() -> broken.validate(report)).isInstanceOf(IllegalStateException.class);
    assertThat(rows("inbox_event", "event_id", report.eventId())).isZero();
  }

  @Test
  void runtimeRoleCannotChangeTheSchema() {
    assertThatThrownBy(() -> jdbc.execute("CREATE TABLE forbidden (id int)"))
        .isInstanceOf(RuntimeException.class);
    assertThatThrownBy(() -> jdbc.execute("DROP TABLE territorial_unit"))
        .isInstanceOf(RuntimeException.class);
  }
}
