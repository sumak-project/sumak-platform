package ec.gob.sumak.ballot.adapter.out;

import ec.gob.sumak.ballot.application.port.BallotEvent;
import ec.gob.sumak.ballot.application.port.EventOutbox;
import java.time.ZoneOffset;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Appends to {@code outbox_event} in the transaction of the state change (the JDBC template joins
 * it). Destination KAFKA, state PENDING; no relay is wired in this slice, so rows wait for the
 * relay slice. The shared sumak-messaging outbox is not used because it pulls OpenTelemetry in
 * (ADR-0008, urna).
 */
public final class PostgresOutboxStore implements EventOutbox {
  private static final String INSERT =
      "INSERT INTO outbox_event (event_id, aggregate_type, aggregate_ref, aggregate_version,"
          + " event_type, schema_version, destination, payload, occurred_at, state)"
          + " VALUES (?, ?, ?, ?, ?, ?, 'KAFKA', ?::jsonb, ?, 'PENDING')";

  private final JdbcTemplate jdbc;
  private final StoreGuard guard = new StoreGuard(LoggerFactory.getLogger(getClass()));

  public PostgresOutboxStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void add(BallotEvent event) {
    guard.call(
        "store_add_outbox",
        () ->
            jdbc.update(
                INSERT,
                event.eventId(),
                event.aggregateType(),
                event.aggregateRef(),
                event.aggregateVersion(),
                event.eventType(),
                event.schemaVersion(),
                event.payload(),
                event.occurredAt().atOffset(ZoneOffset.UTC)));
  }
}
