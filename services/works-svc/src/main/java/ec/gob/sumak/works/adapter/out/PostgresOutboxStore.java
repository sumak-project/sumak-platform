package ec.gob.sumak.works.adapter.out;

import ec.gob.sumak.messaging.JdbcOutbox;
import ec.gob.sumak.messaging.PendingEvent;
import ec.gob.sumak.works.application.port.EventOutbox;
import ec.gob.sumak.works.application.port.OutboxMessage;
import ec.gob.sumak.works.application.port.OutboxStore;
import ec.gob.sumak.works.application.port.WorkPublished;
import ec.gob.sumak.works.application.port.WorkStoreException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Outbox of this service over the shared {@link JdbcOutbox}; it builds the contract payload. */
public final class PostgresOutboxStore extends JdbcOutbox<PostgresOutboxStore.Row, OutboxMessage>
    implements OutboxStore, EventOutbox {
  static final String EVENT_TYPE = "WorkPublished";
  private static final Logger LOG = LoggerFactory.getLogger(PostgresOutboxStore.class);
  private static final JsonMapper MAPPER = JsonMapper.builder().build();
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
      RETURNING u.event_id, u.aggregate_ref, u.event_type, u.payload::text, u.attempts,
                u.occurred_at
      """;

  public PostgresOutboxStore(JdbcTemplate jdbc) {
    super(
        jdbc,
        new Binding<>(LOG, LEASE, "aggregate_ref", OutboxMessage::new, WorkStoreException::new));
  }

  @Override
  public void add(WorkPublished event) {
    var payload = new LinkedHashMap<String, Object>();
    payload.put("eventId", event.eventId().toString());
    payload.put("occurredAt", event.occurredAt().toString());
    payload.put("aggregateId", event.workRef().toString());
    payload.put("aggregateVersion", event.aggregateVersion());
    payload.put("workRef", event.workRef().toString());
    payload.put("parishRef", event.parishRef().toString());
    payload.put("publicationVersion", event.publicationVersion());
    if (event.incidentRef() != null) {
      payload.put("incidentRef", event.incidentRef().toString());
    }
    var row =
        new Row(
            event.eventId(),
            event.workRef(),
            event.aggregateVersion(),
            MAPPER.writeValueAsString(payload),
            event.occurredAt());
    if (!append(row)) {
      // The row lock and version check make this unreachable; never publish state without event.
      throw new IllegalStateException("outbox already holds this work version");
    }
  }

  /** One row of the outbox table. */
  record Row(
      UUID eventId, UUID aggregateRef, long aggregateVersion, String envelope, Instant occurredAt)
      implements PendingEvent {
    @Override
    public String aggregateType() {
      return "PublicWork";
    }

    @Override
    public String eventType() {
      return EVENT_TYPE;
    }

    @Override
    public int schemaVersion() {
      return 1;
    }
  }
}
