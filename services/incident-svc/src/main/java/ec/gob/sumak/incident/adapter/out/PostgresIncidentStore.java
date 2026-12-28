package ec.gob.sumak.incident.adapter.out;

import ec.gob.sumak.incident.application.port.CommandLog;
import ec.gob.sumak.incident.application.port.IncidentStore;
import ec.gob.sumak.incident.application.port.IncidentStoreException;
import ec.gob.sumak.incident.domain.GeoPoint;
import ec.gob.sumak.incident.domain.Incident;
import ec.gob.sumak.incident.domain.IncidentStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Incidents, history and command log. Failures are logged without SQL or values. */
final class PostgresIncidentStore implements IncidentStore, CommandLog {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresIncidentStore.class);
  private static final String OPERATION_NAME = "reportIncident";
  private static final String COLUMNS =
      "id, reporter_ref, work_ref, category, summary, description, parish_ref, status,"
          + " reason_code, client_operation_id, row_version, created_at, updated_at,"
          + " request_digest";
  private static final String SELECT = "SELECT " + COLUMNS + " FROM incident ";
  private static final String INSERT =
      """
      INSERT INTO incident (id, reporter_ref, work_ref, category, summary, description, geom,
        accuracy_m, status, client_operation_id, request_digest, created_at, updated_at,
        row_version)
      VALUES (?, ?, ?, ?, ?, ?, ST_SetSRID(ST_MakePoint(?, ?), 4326), ?, ?, ?, ?, ?, ?, ?)
      ON CONFLICT (reporter_ref, client_operation_id) DO NOTHING
      """;
  private static final String SCOPE =
      " WHERE scope_key = ? AND operation = '" + OPERATION_NAME + "' AND command_id = ?";

  private final JdbcTemplate jdbc;

  PostgresIncidentStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public boolean insert(Incident incident, GeoPoint location, String requestDigest) {
    return guarded(
        "incident_insert",
        () -> {
          boolean inserted =
              jdbc.update(
                      INSERT,
                      incident.id(),
                      incident.reporterRef(),
                      incident.workRef(),
                      incident.category(),
                      incident.summary(),
                      incident.description(),
                      location.longitude(),
                      location.latitude(),
                      location.accuracyMeters(),
                      incident.status().name(),
                      incident.clientOperationId(),
                      requestDigest,
                      timestamp(incident.createdAt()),
                      timestamp(incident.updatedAt()),
                      incident.version())
                  == 1;
          if (inserted) {
            insertMedia(incident);
          }
          return inserted;
        });
  }

  private void insertMedia(Incident incident) {
    short position = 0;
    for (UUID mediaId : incident.mediaIds()) {
      jdbc.update(
          "INSERT INTO incident_media (incident_id, media_id, position) VALUES (?, ?, ?)",
          incident.id(),
          mediaId,
          position++);
    }
    if (!incident.mediaIds().isEmpty()) {
      LOG.atDebug()
          .addKeyValue("operation", "incident_media_insert")
          .addKeyValue("media_count", incident.mediaIds().size())
          .log("incident media stored");
    }
  }

  /** Attaches the media references, in position order, to already mapped incidents. */
  private List<Incident> withMedia(List<Incident> incidents) {
    if (incidents.isEmpty()) {
      return incidents;
    }
    var ids = incidents.stream().map(Incident::id).toList();
    var placeholders = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
    var byIncident = new java.util.HashMap<UUID, List<UUID>>();
    jdbc.query(
        "SELECT incident_id, media_id FROM incident_media WHERE incident_id IN ("
            + placeholders
            + ") ORDER BY incident_id, position",
        rs -> {
          byIncident
              .computeIfAbsent(
                  rs.getObject("incident_id", UUID.class), k -> new java.util.ArrayList<>())
              .add(rs.getObject("media_id", UUID.class));
        },
        ids.toArray());
    return incidents.stream()
        .map(i -> byIncident.containsKey(i.id()) ? i.withMediaIds(byIncident.get(i.id())) : i)
        .toList();
  }

  @Override
  public Optional<Reported> findByClientOperation(UUID reporterRef, UUID clientOperationId) {
    return guarded(
        "incident_find",
        () ->
            jdbc
                .query(
                    SELECT + "WHERE reporter_ref = ? AND client_operation_id = ?",
                    (rs, row) -> new Reported(map(rs), rs.getString("request_digest")),
                    reporterRef,
                    clientOperationId)
                .stream()
                .findFirst()
                .map(
                    r -> new Reported(withMedia(List.of(r.incident())).get(0), r.requestDigest())));
  }

  @Override
  public Optional<Incident> findOwned(UUID reporterRef, UUID incidentId) {
    return guarded(
        "incident_find",
        () -> one(SELECT + "WHERE id = ? AND reporter_ref = ?", incidentId, reporterRef));
  }

  @Override
  public List<Incident> listOwned(UUID reporterRef, Position after, int limit) {
    return guarded(
        "incident_list",
        () ->
            withMedia(
                after == null
                    ? jdbc.query(
                        SELECT + "WHERE reporter_ref = ? ORDER BY created_at DESC, id DESC LIMIT ?",
                        (rs, row) -> map(rs),
                        reporterRef,
                        limit)
                    : jdbc.query(
                        SELECT
                            + "WHERE reporter_ref = ? AND (created_at, id) < (?, ?)"
                            + " ORDER BY created_at DESC, id DESC LIMIT ?",
                        (rs, row) -> map(rs),
                        reporterRef,
                        timestamp(after.createdAt()),
                        after.id(),
                        limit)));
  }

  @Override
  public Optional<Incident> lock(UUID incidentId) {
    return guarded("incident_lock", () -> one(SELECT + "WHERE id = ? FOR UPDATE", incidentId));
  }

  @Override
  public void update(Incident incident) {
    guarded(
        "incident_update",
        () ->
            jdbc.update(
                "UPDATE incident SET status = ?, parish_ref = ?, reason_code = ?, updated_at = ?,"
                    + " row_version = ? WHERE id = ?",
                incident.status().name(),
                incident.parishRef(),
                incident.reasonCode(),
                timestamp(incident.updatedAt()),
                incident.version(),
                incident.id()));
  }

  @Override
  public void appendHistory(Transition transition) {
    guarded(
        "incident_history",
        () ->
            jdbc.update(
                "INSERT INTO incident_status_history (id, incident_id, from_status, to_status,"
                    + " reason, actor_ref, occurred_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
                UUID.randomUUID(),
                transition.to().id(),
                transition.from(),
                transition.to().status().name(),
                transition.reason(),
                transition.actorRef(),
                timestamp(transition.to().updatedAt())));
  }

  @Override
  public long countValidatingSince(Instant createdBefore) {
    return guarded(
        "incident_count_stale",
        () ->
            jdbc.queryForObject(
                "SELECT count(*) FROM incident WHERE status = 'VALIDATING' AND created_at < ?",
                Long.class,
                timestamp(createdBefore)));
  }

  @Override
  public Optional<Recorded> claim(
      UUID reporterRef, UUID commandId, String digest, UUID resourceRef) {
    return guarded(
        "command_claim",
        () -> {
          // A concurrent claim of the same key blocks here until the other transaction ends.
          int inserted =
              jdbc.update(
                  "INSERT INTO idempotency_record (scope_key, operation, command_id,"
                      + " request_digest, resource_ref) VALUES (?, ?, ?, ?, ?)"
                      + " ON CONFLICT DO NOTHING",
                  reporterRef.toString(),
                  OPERATION_NAME,
                  commandId,
                  digest,
                  resourceRef);
          if (inserted == 1) {
            return Optional.empty();
          }
          return Optional.of(
              jdbc.queryForObject(
                  "SELECT request_digest, resource_ref FROM idempotency_record" + SCOPE,
                  (rs, row) ->
                      new Recorded(
                          rs.getString("request_digest"), rs.getObject("resource_ref", UUID.class)),
                  reporterRef.toString(),
                  commandId));
        });
  }

  @Override
  public void repoint(UUID reporterRef, UUID commandId, UUID resourceRef) {
    guarded(
        "command_repoint",
        () ->
            jdbc.update(
                "UPDATE idempotency_record SET resource_ref = ?" + SCOPE,
                resourceRef,
                reporterRef.toString(),
                commandId));
  }

  private Optional<Incident> one(String sql, Object... arguments) {
    return withMedia(jdbc.query(sql, (rs, row) -> map(rs), arguments)).stream().findFirst();
  }

  private static Incident map(ResultSet rs) throws SQLException {
    return new Incident(
        rs.getObject("id", UUID.class),
        rs.getObject("reporter_ref", UUID.class),
        rs.getObject("work_ref", UUID.class),
        rs.getString("category"),
        rs.getString("summary"),
        rs.getString("description"),
        rs.getObject("parish_ref", UUID.class),
        IncidentStatus.valueOf(rs.getString("status")),
        rs.getString("reason_code"),
        rs.getObject("client_operation_id", UUID.class),
        rs.getLong("row_version"),
        rs.getObject("created_at", OffsetDateTime.class).toInstant(),
        rs.getObject("updated_at", OffsetDateTime.class).toInstant());
  }

  private static OffsetDateTime timestamp(Instant instant) {
    return instant.atOffset(ZoneOffset.UTC);
  }

  private static <T> T guarded(String operation, Supplier<T> work) {
    try {
      return work.get();
    } catch (DataAccessException failure) {
      LOG.atError()
          .addKeyValue("operation", operation)
          .addKeyValue("error_code", "STORE_UNAVAILABLE")
          .log("incident store failed: {}", failure.getClass().getSimpleName());
      throw new IncidentStoreException(failure);
    }
  }
}
