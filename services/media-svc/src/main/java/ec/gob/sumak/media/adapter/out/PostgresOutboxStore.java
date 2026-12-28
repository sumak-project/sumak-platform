package ec.gob.sumak.media.adapter.out;

import ec.gob.sumak.media.application.port.EventOutbox;
import ec.gob.sumak.media.application.port.MediaEvent;
import ec.gob.sumak.media.application.port.MediaStoreException;
import ec.gob.sumak.media.application.port.OutboxMessage;
import ec.gob.sumak.media.application.port.OutboxStore;
import ec.gob.sumak.messaging.JdbcOutbox;
import ec.gob.sumak.messaging.PendingEvent;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Outbox of this service over the shared {@link JdbcOutbox}. It appends the events in the
 * transaction of the state change and, as the relay store, leases them for {@code
 * OutboxRelayService}; without a broker they stay PENDING.
 */
public final class PostgresOutboxStore extends JdbcOutbox<PostgresOutboxStore.Row, OutboxMessage>
    implements EventOutbox, OutboxStore {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresOutboxStore.class);
  private static final JsonMapper MAPPER = JsonMapper.builder().build();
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
        new Binding<>(LOG, LEASE, "aggregate_ref", OutboxMessage::new, MediaStoreException::new));
  }

  @Override
  public void add(MediaEvent event) {
    var payload = payload(event);
    var row =
        new Row(
            event.eventId(),
            event.mediaRef(),
            event.aggregateVersion(),
            event.type().wireName(),
            MAPPER.writeValueAsString(payload),
            event.occurredAt());
    if (!append(row)) {
      // The intent row lock makes this unreachable; never change state without its event.
      throw new IllegalStateException("outbox already holds this media version");
    }
  }

  /**
   * The stored envelope. MediaUploaded carries {@code status} (READY), the others carry {@code
   * state}; no URL, key, coordinates or personal data.
   */
  static Map<String, Object> payload(MediaEvent event) {
    var payload = new LinkedHashMap<String, Object>();
    payload.put("eventId", event.eventId().toString());
    payload.put("occurredAt", event.occurredAt().toString());
    payload.put("aggregateId", event.mediaRef().toString());
    payload.put("aggregateVersion", event.aggregateVersion());
    payload.put("mediaRef", event.mediaRef().toString());
    payload.put("resourceKind", event.resourceKind().name());
    payload.put(
        event.type() == MediaEvent.Type.MEDIA_UPLOADED ? "status" : "state", event.status().name());
    payload.put("version", event.aggregateVersion());
    if (event.reasonCode() != null) {
      payload.put("reasonCode", event.reasonCode());
    }
    return payload;
  }

  /** One row of the outbox table. */
  record Row(
      UUID eventId,
      UUID aggregateRef,
      long aggregateVersion,
      String eventType,
      String envelope,
      Instant occurredAt)
      implements PendingEvent {
    @Override
    public String aggregateType() {
      return "MediaObject";
    }

    @Override
    public int schemaVersion() {
      return 1;
    }
  }
}
