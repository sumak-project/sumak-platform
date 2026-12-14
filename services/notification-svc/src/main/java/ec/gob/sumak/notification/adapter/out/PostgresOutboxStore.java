package ec.gob.sumak.notification.adapter.out;

import ec.gob.sumak.messaging.JdbcOutbox;
import ec.gob.sumak.notification.application.port.NotificationStoreException;
import ec.gob.sumak.notification.application.port.OutboxEvent;
import ec.gob.sumak.notification.application.port.OutboxMessage;
import ec.gob.sumak.notification.application.port.OutboxStore;
import ec.gob.sumak.notification.application.port.OutboxWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Outbox over the service database. {@link #append} joins the caller's transaction (the
 * JdbcTemplate uses the transaction-bound connection), so the event row and the state change commit
 * together. The Kafka key is the recipient reference of the payload (the aggregate reference when
 * absent). The relay side leases Kafka rows with {@code SKIP LOCKED}, so several instances can
 * relay safely. Failures carry no SQL text or values.
 */
final class PostgresOutboxStore extends JdbcOutbox<OutboxEvent, OutboxMessage>
    implements OutboxStore, OutboxWriter {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresOutboxStore.class);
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

  PostgresOutboxStore(JdbcTemplate jdbc) {
    super(
        jdbc,
        new Binding<>(
            LOG,
            LEASE,
            "key_ref",
            OutboxMessage::new,
            failure -> new NotificationStoreException("outbox operation failed", failure)));
  }
}
