package ec.gob.sumak.incident.adapter.out;

import ec.gob.sumak.incident.application.port.IncidentStoreException;
import ec.gob.sumak.incident.application.port.OutboxMessage;
import ec.gob.sumak.incident.application.port.OutboxStore;
import ec.gob.sumak.incident.application.port.OutboxWriter;
import ec.gob.sumak.incident.domain.GeoPoint;
import ec.gob.sumak.incident.domain.Incident;
import ec.gob.sumak.incident.domain.IncidentStatus;
import ec.gob.sumak.messaging.JdbcOutbox;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Builds the envelopes of contracts/events/incident-v1 and stores them. An acknowledged
 * IncidentReported row is deleted at once, so the GPS point does not outlive its delivery
 * (ADR-0022).
 */
final class PostgresOutboxStore extends JdbcOutbox<OutboxRow, OutboxMessage>
    implements OutboxStore, OutboxWriter {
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
      RETURNING u.event_id, u.aggregate_ref AS key_ref, u.event_type, u.payload::text AS payload,
                u.attempts, u.occurred_at
      """;

  private final JdbcTemplate jdbc;

  PostgresOutboxStore(JdbcTemplate jdbc) {
    super(
        jdbc,
        new Binding<>(LOG, LEASE, "key_ref", OutboxMessage::new, IncidentStoreException::new));
    this.jdbc = jdbc;
  }

  @Override
  public void incidentReported(Incident incident, GeoPoint location) {
    var eventId = UUID.randomUUID();
    var body = envelope(eventId, incident);
    body.put("category", incident.category());
    body.putObject("location")
        .put("latitude", location.latitude())
        .put("longitude", location.longitude())
        .put("accuracyMeters", location.accuracyMeters());
    store(eventId, OutboxRow.REPORTED, incident, body);
  }

  @Override
  public void statusChanged(Incident incident) {
    var eventId = UUID.randomUUID();
    var body = envelope(eventId, incident);
    body.put("recipientRef", incident.reporterRef().toString());
    boolean rejected = incident.status() == IncidentStatus.REJECTED;
    body.put("status", rejected ? "REJECTED" : "ACCEPTED");
    if (rejected) {
      body.put("reasonCode", incident.reasonCode());
    }
    store(eventId, OutboxRow.STATUS_CHANGED, incident, body);
  }

  @Override
  public void markPublished(OutboxMessage message, Instant publishedAt) {
    if (!OutboxRow.REPORTED.equals(message.eventType())) {
      super.markPublished(message, publishedAt);
      return;
    }
    try {
      jdbc.update("DELETE FROM outbox_event WHERE event_id = ?", message.eventId());
      LOG.atDebug()
          .addKeyValue("operation", "outbox_delete")
          .log("Delivered event {} deleted", message.eventId());
    } catch (DataAccessException failure) {
      LOG.atError()
          .addKeyValue("operation", "outbox_delete")
          .addKeyValue("error_code", "STORE_UNAVAILABLE")
          .log("outbox delete failed: {}", failure.getClass().getSimpleName());
      throw new IncidentStoreException(failure);
    }
  }

  private static ObjectNode envelope(UUID eventId, Incident incident) {
    var body = MAPPER.createObjectNode();
    body.put("eventId", eventId.toString());
    body.put("occurredAt", incident.updatedAt().toString());
    body.put("aggregateId", incident.id().toString());
    body.put("aggregateVersion", incident.version());
    body.put("incidentRef", incident.id().toString());
    return body;
  }

  private void store(UUID eventId, String type, Incident incident, ObjectNode body) {
    append(
        new OutboxRow(
            eventId,
            type,
            incident.id(),
            incident.version(),
            MAPPER.writeValueAsString(body),
            incident.updatedAt()));
  }
}
