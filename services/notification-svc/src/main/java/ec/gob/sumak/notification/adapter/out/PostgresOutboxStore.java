package ec.gob.sumak.notification.adapter.out;

import ec.gob.sumak.notification.application.port.NotificationStoreException;
import ec.gob.sumak.notification.application.port.OutboxEvent;
import ec.gob.sumak.notification.application.port.OutboxMessage;
import ec.gob.sumak.notification.application.port.OutboxStore;
import ec.gob.sumak.notification.application.port.OutboxWriter;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Outbox over the service database. {@link #append} joins the caller's transaction (the
 * JdbcTemplate uses the transaction-bound connection), so the event row and the state change commit
 * together. The Kafka key is the recipient reference of the payload (the aggregate reference when
 * absent). The relay side leases Kafka rows with {@code SKIP LOCKED}, so several instances can
 * relay safely. Failures carry no SQL text or values.
 */
final class PostgresOutboxStore implements OutboxStore, OutboxWriter {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresOutboxStore.class);
  private static final String INSERT =
      """
      INSERT INTO outbox_event (event_id, aggregate_type, aggregate_ref, aggregate_version,
        event_type, schema_version, destination, payload, occurred_at)
      VALUES (?, ?, ?, ?, ?, ?, 'KAFKA', ?::jsonb, ?)
      ON CONFLICT (aggregate_type, aggregate_ref, aggregate_version, event_type, destination)
      DO NOTHING
      """;
  private static final String LEASE =
      """
      WITH due AS (
        SELECT o.event_id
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
      WHERE u.event_id = due.event_id
      RETURNING u.event_id,
                COALESCE((u.payload #>> '{payload,recipientRef}')::uuid, u.aggregate_ref) AS key_ref,
                u.event_type, u.payload::text AS payload, u.attempts, u.occurred_at
      """;
  private static final String MARK_PUBLISHED =
      """
      UPDATE outbox_event
      SET state = 'PUBLISHED', published_at = ?, lease_until = NULL, next_attempt_at = NULL
      WHERE event_id = ? AND state = 'PENDING'
      """;
  private static final String RESCHEDULE =
      """
      UPDATE outbox_event
      SET attempts = attempts + 1, next_attempt_at = ?, lease_until = NULL
      WHERE event_id = ? AND state = 'PENDING' AND lease_until = ?
      """;

  private final JdbcTemplate jdbc;

  PostgresOutboxStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public boolean append(OutboxEvent event) {
    try {
      int rows =
          jdbc.update(
              INSERT,
              event.eventId(),
              event.aggregateType(),
              event.aggregateRef(),
              event.aggregateVersion(),
              event.eventType(),
              event.schemaVersion(),
              event.envelope(),
              Timestamp.from(event.occurredAt()));
      LOG.atDebug()
          .addKeyValue("operation", "outbox_append")
          .log("outbox row appended={} event_id={}", rows == 1, event.eventId());
      return rows == 1;
    } catch (DataAccessException failure) {
      throw storeFailure("outbox_append", failure);
    }
  }

  @Override
  public List<OutboxMessage> lease(int limit, Instant now, Instant leaseUntil) {
    try {
      return jdbc
          .query(
              LEASE,
              (rs, row) ->
                  new Leased(
                      rs.getObject("occurred_at", OffsetDateTime.class),
                      new OutboxMessage(
                          rs.getObject("event_id", UUID.class),
                          rs.getObject("key_ref", UUID.class),
                          rs.getString("event_type"),
                          rs.getString("payload"),
                          rs.getInt("attempts"),
                          leaseUntil)),
              timestamp(now),
              timestamp(now),
              limit,
              timestamp(leaseUntil))
          .stream()
          // RETURNING does not keep the order of the selection.
          .sorted((left, right) -> left.occurredAt().compareTo(right.occurredAt()))
          .map(Leased::message)
          .toList();
    } catch (DataAccessException failure) {
      throw storeFailure("store_lease_outbox", failure);
    }
  }

  @Override
  public void markPublished(OutboxMessage message, Instant publishedAt) {
    try {
      jdbc.update(MARK_PUBLISHED, timestamp(publishedAt), message.eventId());
    } catch (DataAccessException failure) {
      throw storeFailure("store_mark_published", failure);
    }
  }

  @Override
  public void reschedule(OutboxMessage message, Instant nextAttemptAt) {
    try {
      jdbc.update(
          RESCHEDULE, timestamp(nextAttemptAt), message.eventId(), timestamp(message.leaseUntil()));
    } catch (DataAccessException failure) {
      throw storeFailure("store_reschedule_outbox", failure);
    }
  }

  private static NotificationStoreException storeFailure(
      String operation, DataAccessException failure) {
    LOG.atError()
        .addKeyValue("operation", operation)
        .addKeyValue("error_code", "STORE_UNAVAILABLE")
        .log("outbox store failed: {}", failure.getClass().getSimpleName());
    return new NotificationStoreException("outbox operation failed", failure);
  }

  private static OffsetDateTime timestamp(Instant instant) {
    return instant.atOffset(ZoneOffset.UTC);
  }

  private record Leased(OffsetDateTime occurredAt, OutboxMessage message) {}
}
