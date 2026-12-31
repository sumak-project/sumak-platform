package ec.gob.sumak.engagement.adapter.out;

import ec.gob.sumak.engagement.application.port.EngagementEvent;
import ec.gob.sumak.engagement.application.port.EngagementStoreException;
import ec.gob.sumak.engagement.application.port.EventOutbox;
import ec.gob.sumak.messaging.JdbcOutbox;
import ec.gob.sumak.messaging.PendingEvent;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Outbox of this service over the shared {@link JdbcOutbox}: {@code add} joins the transaction of
 * the state change, so the event row and the new content state commit together. No relay is wired
 * yet (no broker in this slice), so rows stay PENDING until the relay slice; the lease statement is
 * the standard one of the shared outbox for that slice.
 */
public final class PostgresOutboxStore extends JdbcOutbox<PostgresOutboxStore.Row, OutboxMessage>
    implements EventOutbox {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresOutboxStore.class);
  static final String LEASE =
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
      RETURNING u.event_id, u.aggregate_ref, u.event_type, u.payload::text, u.attempts,
                u.occurred_at
      """;

  public PostgresOutboxStore(JdbcTemplate jdbc) {
    super(
        jdbc,
        new Binding<>(
            LOG, LEASE, "aggregate_ref", OutboxMessage::new, EngagementStoreException::new));
  }

  @Override
  public void add(EngagementEvent event) {
    var row =
        new Row(
            event.eventId(),
            event.aggregateType(),
            event.aggregateRef(),
            event.aggregateVersion(),
            event.eventType(),
            event.schemaVersion(),
            event.payload(),
            event.occurredAt());
    if (!append(row)) {
      // The optimistic update makes this unreachable; never change state without its event.
      throw new IllegalStateException("outbox already holds this content version");
    }
  }

  /** One row of the outbox table. */
  record Row(
      UUID eventId,
      String aggregateType,
      UUID aggregateRef,
      long aggregateVersion,
      String eventType,
      int schemaVersion,
      String envelope,
      Instant occurredAt)
      implements PendingEvent {}
}
