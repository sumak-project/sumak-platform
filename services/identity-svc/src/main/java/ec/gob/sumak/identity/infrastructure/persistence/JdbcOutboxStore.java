package ec.gob.sumak.identity.infrastructure.persistence;

import ec.gob.sumak.identity.application.port.OutboxMessage;
import ec.gob.sumak.identity.application.port.OutboxStore;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Leases Kafka outbox rows with {@code SKIP LOCKED}, so several instances can relay safely. */
public final class JdbcOutboxStore implements OutboxStore {
  private static final Logger LOG = LoggerFactory.getLogger(JdbcOutboxStore.class);
  private static final String LEASE =
      """
      WITH due AS (
        SELECT o.id AS event_id
        FROM outbox_event o
        WHERE o.destination = 'KAFKA'
          AND o.state = 'PENDING'
          AND (o.next_attempt_at IS NULL OR o.next_attempt_at <= ?)
          AND (o.lease_until IS NULL OR o.lease_until <= ?)
          AND NOT EXISTS (
            SELECT 1
            FROM outbox_event earlier
            WHERE earlier.destination = o.destination
              AND earlier.aggregate_type = o.aggregate_type
              AND earlier.aggregate_ref = o.aggregate_ref
              AND earlier.state = 'PENDING'
              AND earlier.aggregate_version < o.aggregate_version)
        ORDER BY o.occurred_at
        LIMIT ?
        FOR UPDATE SKIP LOCKED
      )
      UPDATE outbox_event u
      SET lease_until = ?
      FROM due
      WHERE u.id = due.event_id
      RETURNING u.id AS event_id, u.aggregate_ref, u.event_type, u.payload::text, u.attempts,
                u.occurred_at
      """;
  private static final String MARK_PUBLISHED =
      """
      UPDATE outbox_event
      SET state = 'PUBLISHED', published_at = ?, lease_until = NULL, next_attempt_at = NULL
      WHERE id = ? AND state = 'PENDING'
      """;
  private static final String RESCHEDULE =
      """
      UPDATE outbox_event
      SET attempts = attempts + 1, next_attempt_at = ?, lease_until = NULL
      WHERE id = ? AND state = 'PENDING' AND lease_until = ?
      """;

  private final DataSource dataSource;

  public JdbcOutboxStore(DataSource dataSource) {
    this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
  }

  @Override
  public List<OutboxMessage> lease(int limit, Instant now, Instant leaseUntil) {
    try (var connection = dataSource.getConnection();
        var statement = connection.prepareStatement(LEASE)) {
      statement.setObject(1, timestamp(now));
      statement.setObject(2, timestamp(now));
      statement.setInt(3, limit);
      statement.setObject(4, timestamp(leaseUntil));
      var leased = new ArrayList<Leased>();
      try (var result = statement.executeQuery()) {
        while (result.next()) {
          leased.add(
              new Leased(
                  result.getObject("occurred_at", OffsetDateTime.class),
                  new OutboxMessage(
                      result.getObject("event_id", UUID.class),
                      result.getObject("aggregate_ref", UUID.class),
                      result.getString("event_type"),
                      result.getString("payload"),
                      result.getInt("attempts"),
                      leaseUntil)));
        }
      }
      LOG.atDebug()
          .addKeyValue("operation", "identity.outbox.lease")
          .log("leased {} outbox events", leased.size());
      // RETURNING does not keep the order of the selection.
      return leased.stream()
          .sorted((left, right) -> left.occurredAt().compareTo(right.occurredAt()))
          .map(Leased::message)
          .toList();
    } catch (SQLException failure) {
      failed("identity.outbox.lease", failure);
      throw new IllegalStateException("failed to lease outbox events", failure);
    }
  }

  @Override
  public void markPublished(OutboxMessage message, Instant publishedAt) {
    try (var connection = dataSource.getConnection();
        var statement = connection.prepareStatement(MARK_PUBLISHED)) {
      statement.setObject(1, timestamp(publishedAt));
      statement.setObject(2, message.eventId());
      statement.executeUpdate();
      LOG.atDebug()
          .addKeyValue("operation", "identity.outbox.publish")
          .log("outbox event marked as published");
    } catch (SQLException failure) {
      failed("identity.outbox.publish", failure);
      throw new IllegalStateException("failed to mark outbox event as published", failure);
    }
  }

  @Override
  public void reschedule(OutboxMessage message, Instant nextAttemptAt) {
    try (var connection = dataSource.getConnection();
        var statement = connection.prepareStatement(RESCHEDULE)) {
      statement.setObject(1, timestamp(nextAttemptAt));
      statement.setObject(2, message.eventId());
      statement.setObject(3, timestamp(message.leaseUntil()));
      statement.executeUpdate();
      LOG.atWarn()
          .addKeyValue("operation", "identity.outbox.publish")
          .log("outbox event rescheduled after {} prior attempts", message.attempts());
    } catch (SQLException failure) {
      failed("identity.outbox.publish", failure);
      throw new IllegalStateException("failed to reschedule outbox event", failure);
    }
  }

  /** Only the exception type is logged: SQL messages can echo row values. */
  private static void failed(String operation, SQLException failure) {
    LOG.atError()
        .addKeyValue("operation", operation)
        .addKeyValue("error_code", "OUTBOX_STORE_FAILED")
        .log("outbox store failure: {}", failure.getClass().getSimpleName());
  }

  private static OffsetDateTime timestamp(Instant instant) {
    return instant.atOffset(ZoneOffset.UTC);
  }

  private record Leased(OffsetDateTime occurredAt, OutboxMessage message) {}
}
