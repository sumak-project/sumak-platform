package ec.gob.sumak.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class JdbcOutboxTest {
  @Container
  private static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>("postgres:16-alpine");

  private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

  /** Same four parameters as the production statements: now, now, limit, lease end. */
  private static final String LEASE =
      """
      WITH due AS (
        SELECT event_id FROM outbox_event
        WHERE state = 'PENDING'
          AND (next_attempt_at IS NULL OR next_attempt_at <= ?)
          AND (lease_until IS NULL OR lease_until <= ?)
        ORDER BY occurred_at
        LIMIT ?
      )
      UPDATE outbox_event u
      SET lease_until = ?
      FROM due
      WHERE u.event_id = due.event_id
      RETURNING u.event_id, u.aggregate_ref, u.event_type, u.payload::text AS payload, u.attempts,
                u.occurred_at
      """;

  private static JdbcTemplate jdbc;

  private record Pending(
      UUID eventId,
      String aggregateType,
      UUID aggregateRef,
      long aggregateVersion,
      String eventType,
      int schemaVersion,
      String envelope,
      Instant occurredAt)
      implements PendingEvent {
    static Pending at(Instant occurredAt) {
      return new Pending(
          UUID.randomUUID(), "thing", UUID.randomUUID(), 1, "Changed", 1, "{}", occurredAt);
    }
  }

  private static final class StoreFailure extends RuntimeException {
    private static final long serialVersionUID = 1L;

    StoreFailure(Throwable cause) {
      super("outbox operation failed", cause);
    }
  }

  @BeforeAll
  static void createSchema() {
    jdbc =
        new JdbcTemplate(
            new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
    jdbc.execute(
        """
        CREATE TABLE outbox_event (
          event_id uuid PRIMARY KEY, aggregate_type text, aggregate_ref uuid,
          aggregate_version bigint, event_type text, schema_version int, destination text,
          payload jsonb, occurred_at timestamptz, state text NOT NULL DEFAULT 'PENDING',
          attempts int NOT NULL DEFAULT 0, next_attempt_at timestamptz,
          lease_until timestamptz, published_at timestamptz,
          UNIQUE (aggregate_type, aggregate_ref, aggregate_version, event_type, destination))
        """);
  }

  private static JdbcOutbox<Pending, TestEvent> outbox(JdbcTemplate template) {
    return new JdbcOutbox<>(
        template,
        new JdbcOutbox.Binding<>(
            LoggerFactory.getLogger(JdbcOutboxTest.class),
            LEASE,
            "aggregate_ref",
            TestEvent::new,
            StoreFailure::new));
  }

  @Test
  void appendsOnceLeasesInOrderReschedulesAndPublishes() {
    var outbox = outbox(jdbc);
    var later = Pending.at(NOW.plusSeconds(1));
    var earlier = Pending.at(NOW);
    assertThat(outbox.append(later)).isTrue();
    assertThat(outbox.append(earlier)).isTrue();
    assertThat(outbox.append(earlier)).isFalse();

    var until = NOW.plusSeconds(30);
    var leased = outbox.lease(10, NOW, until);
    assertThat(leased)
        .extracting(TestEvent::eventId)
        .containsExactly(earlier.eventId(), later.eventId());

    outbox.reschedule(leased.get(0), NOW.plusSeconds(5));
    outbox.markPublished(leased.get(1), NOW);

    assertThat(
            jdbc.queryForObject(
                "SELECT attempts FROM outbox_event WHERE event_id = ?",
                Integer.class,
                earlier.eventId()))
        .isOne();
    assertThat(
            jdbc.queryForObject(
                "SELECT state FROM outbox_event WHERE event_id = ?", String.class, later.eventId()))
        .isEqualTo("PUBLISHED");
  }

  @Test
  void everyFailureBecomesTheStoreExceptionOfTheService() {
    var broken =
        outbox(
            new JdbcTemplate(
                new DriverManagerDataSource("jdbc:postgresql://127.0.0.1:1/none", "x", "x")));
    var pending = Pending.at(NOW);
    var message = TestEvent.of("Changed", 0);

    assertThatThrownBy(() -> broken.append(pending)).isInstanceOf(StoreFailure.class);
    assertThatThrownBy(() -> broken.lease(1, NOW, NOW)).isInstanceOf(StoreFailure.class);
    assertThatThrownBy(() -> broken.markPublished(message, NOW)).isInstanceOf(StoreFailure.class);
    assertThatThrownBy(() -> broken.reschedule(message, NOW)).isInstanceOf(StoreFailure.class);
  }
}
