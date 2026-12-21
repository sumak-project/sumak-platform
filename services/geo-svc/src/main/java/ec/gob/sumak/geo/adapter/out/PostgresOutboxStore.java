package ec.gob.sumak.geo.adapter.out;

import ec.gob.sumak.geo.application.GeoStoreException;
import ec.gob.sumak.geo.application.OutboxEvent;
import ec.gob.sumak.geo.application.port.ValidationOutbox;
import ec.gob.sumak.messaging.JdbcOutbox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

final class PostgresOutboxStore extends JdbcOutbox<OutboxEvent, OutboxMessage>
    implements ValidationOutbox {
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
      RETURNING u.event_id, u.aggregate_ref, u.event_type, u.payload::text AS payload, u.attempts,
                u.occurred_at
      """;

  PostgresOutboxStore(JdbcTemplate jdbc) {
    super(
        jdbc,
        new Binding<>(
            LOG,
            LEASE,
            "aggregate_ref",
            OutboxMessage::new,
            failure -> new GeoStoreException("outbox operation failed", failure)));
  }
}
