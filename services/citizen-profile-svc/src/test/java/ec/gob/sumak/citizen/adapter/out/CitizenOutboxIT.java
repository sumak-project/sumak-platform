package ec.gob.sumak.citizen.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.citizen.application.ApplyIdentityLinkedService;
import ec.gob.sumak.citizen.application.IdentityLinkedEvent;
import ec.gob.sumak.citizen.application.port.OutboxStore;
import ec.gob.sumak.citizen.domain.ProfileStatus;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

/** Real PostgreSQL: the outbox row commits or rolls back with the profile change; relay leasing. */
class CitizenOutboxIT {
  private static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");
  private static PostgreSQLContainer<?> postgres;
  private static DataSource dataSource;
  private static JdbcTemplate jdbc;
  private static OutboxStore outbox;
  private static ApplyIdentityLinkedService consumer;

  @BeforeAll
  static void start() throws SQLException {
    postgres = new PostgreSQLContainer<>("postgres:16.16-alpine");
    postgres.start();
    CitizenDatabase.bootstrapRoles(postgres);
    CitizenDatabase.migrate(postgres);
    dataSource = CitizenDatabase.runtimeDataSource(postgres);
    jdbc = new JdbcTemplate(dataSource);
    outbox = CitizenTestWiring.outboxStore(dataSource);
    consumer = CitizenTestWiring.applyIdentityLinked(dataSource);
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  @BeforeEach
  void empty() {
    jdbc.update("DELETE FROM outbox_event");
  }

  private static int rows() {
    return jdbc.queryForObject("SELECT count(*) FROM outbox_event", Integer.class);
  }

  /** A new connection, outside the transaction under test (DriverManagerDataSource, no pool). */
  private static int rowsFromAnotherConnection() {
    try (var connection = dataSource.getConnection();
        var statement = connection.createStatement();
        var result = statement.executeQuery("SELECT count(*) FROM outbox_event")) {
      result.next();
      return result.getInt(1);
    } catch (SQLException failure) {
      throw new IllegalStateException(failure);
    }
  }

  private static IdentityLinkedEvent event(UUID account, String status, long version) {
    return IdentityLinkedEvent.of(UUID.randomUUID(), account, "CITIZEN", status, version, NOW);
  }

  @Test
  void aProfileStatusChangeWritesExactlyOneOutboxRowInTheSameTransaction() {
    var account = UUID.randomUUID();
    consumer.apply(event(account, "PENDING", 1));
    assertThat(rows()).isZero();

    consumer.apply(event(account, "ACTIVE", 2));

    assertThat(rows()).isEqualTo(1);
    var row =
        jdbc.queryForMap(
            "SELECT event_type, destination, state, attempts, aggregate_version,"
                + " payload->>'aggregateVersion' AS version, payload->'payload'->>'version' AS pv"
                + " FROM outbox_event");
    assertThat(row)
        .containsEntry("event_type", "CitizenProfileUpdated")
        .containsEntry("destination", "KAFKA")
        .containsEntry("state", "PENDING")
        .containsEntry("attempts", 0)
        .containsEntry("aggregate_version", 2L)
        .containsEntry("version", "2")
        .containsEntry("pv", "2");
  }

  @Test
  void aRolledBackTransactionWritesZeroOutboxRows() {
    var recorder = CitizenTestWiring.profileEventRecorder(dataSource, "dev");
    var unitOfWork = CitizenTestWiring.unitOfWork(dataSource);

    assertThatThrownBy(
            () ->
                unitOfWork.inTransaction(
                    () -> {
                      recorder.completed(UUID.randomUUID(), ProfileStatus.ACTIVE, 1);
                      assertThat(rowsFromAnotherConnection())
                          .isZero(); // uncommitted: invisible outside
                      throw new IllegalStateException("force rollback");
                    }))
        .isInstanceOf(IllegalStateException.class);

    assertThat(rows()).isZero();
  }

  @Test
  void aCommittedTransactionWritesTheRowAndADuplicateIsNotAppendedTwice() {
    var recorder = CitizenTestWiring.profileEventRecorder(dataSource, "dev");
    var unitOfWork = CitizenTestWiring.unitOfWork(dataSource);
    var citizen = UUID.randomUUID();

    unitOfWork.inTransaction(
        () -> {
          recorder.completed(citizen, ProfileStatus.ACTIVE, 1);
          recorder.completed(citizen, ProfileStatus.ACTIVE, 1);
          return null;
        });

    assertThat(rows()).isEqualTo(1);
  }

  @Test
  void leaseReturnsOnlyTheLowestPendingVersionAndHonoursTheLease() {
    var recorder = CitizenTestWiring.profileEventRecorder(dataSource, "dev");
    var citizen = UUID.randomUUID();
    recorder.updated(citizen, List.of("status"), 2);
    recorder.updated(citizen, List.of("language"), 3);

    var first = outbox.lease(10, NOW, NOW.plus(Duration.ofMinutes(2)));

    assertThat(first).hasSize(1);
    assertThat(first.getFirst().payload()).contains("\"aggregateVersion\": \"2\"");
    assertThat(outbox.lease(10, NOW, NOW.plus(Duration.ofMinutes(2)))).isEmpty();

    outbox.markPublished(first.getFirst(), NOW);
    var second = outbox.lease(10, NOW.plusSeconds(1), NOW.plus(Duration.ofMinutes(2)));
    assertThat(second).hasSize(1);
    assertThat(second.getFirst().payload()).contains("\"aggregateVersion\": \"3\"");
  }

  @Test
  void rescheduleCountsTheAttemptAndHidesTheEventUntilTheDelayPassed() {
    var recorder = CitizenTestWiring.profileEventRecorder(dataSource, "dev");
    recorder.completed(UUID.randomUUID(), ProfileStatus.ACTIVE, 1);
    var leased = outbox.lease(10, NOW, NOW.plus(Duration.ofMinutes(2))).getFirst();

    outbox.reschedule(leased, NOW.plusSeconds(1));

    assertThat(jdbc.queryForObject("SELECT attempts FROM outbox_event", Integer.class))
        .isEqualTo(1);
    assertThat(outbox.lease(10, NOW, NOW.plus(Duration.ofMinutes(2)))).isEmpty();
    assertThat(outbox.lease(10, NOW.plusSeconds(1), NOW.plus(Duration.ofMinutes(2)))).hasSize(1);
  }

  @Test
  void migrationConstraintsRejectBadRows() {
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO outbox_event (event_id, aggregate_type, aggregate_ref,"
                        + " aggregate_version, event_type, schema_version, destination, payload,"
                        + " occurred_at) VALUES (gen_random_uuid(), 't', gen_random_uuid(), 1,"
                        + " 'E', 1, 'SMTP', '{}'::jsonb, now())"))
        .isInstanceOf(org.springframework.dao.DataAccessException.class);
  }
}
