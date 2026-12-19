package ec.gob.sumak.works.adapter.out;

import ec.gob.sumak.works.application.port.CommandLog;
import ec.gob.sumak.works.application.port.PublishedWorks;
import ec.gob.sumak.works.application.port.WorkRepository;
import ec.gob.sumak.works.application.port.WorkStoreException;
import ec.gob.sumak.works.domain.Work;
import ec.gob.sumak.works.domain.WorkStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Works, status history and idempotency records over {@code sumak_works_write}. */
public final class PostgresWorkStore implements WorkRepository, CommandLog, PublishedWorks {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresWorkStore.class);
  private static final String OPERATION = "PublishWork";
  private static final String COLUMNS =
      "id, title, parish_ref, status, published_at, publication_version, row_version, incident_ref";

  private final JdbcTemplate jdbc;

  public PostgresWorkStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<Work> lock(UUID workRef) {
    return run(
        "store_lock_work",
        () ->
            jdbc
                .query(
                    "SELECT " + COLUMNS + " FROM public_work WHERE id = ? FOR UPDATE",
                    (rs, row) -> work(rs),
                    workRef)
                .stream()
                .findFirst());
  }

  @Override
  public void savePublication(Work previous, Work published, UUID actorRef) {
    var at = published.publishedAt().atOffset(ZoneOffset.UTC);
    run(
        "store_save_publication",
        () -> {
          jdbc.update(
              """
              UPDATE public_work
              SET status = ?, published_at = ?, publication_version = ?, row_version = ?,
                  incident_ref = ?, updated_at = ?
              WHERE id = ?
              """,
              published.status().name(),
              at,
              published.publicationVersion(),
              published.version(),
              published.incidentRef(),
              at,
              published.id());
          return jdbc.update(
              """
              INSERT INTO work_status_history
                (id, work_id, previous_status, new_status, reason, actor_ref, occurred_at)
              VALUES (?, ?, ?, ?, 'PUBLISHED', ?, ?)
              """,
              UUID.randomUUID(),
              published.id(),
              previous.status().name(),
              published.status().name(),
              actorRef,
              at);
        });
  }

  @Override
  public Optional<Entry> find(UUID actorRef, UUID commandId) {
    return run(
        "store_find_command",
        () ->
            jdbc
                .query(
                    """
                    SELECT request_digest, resource_ref, result_publication_version, result_version
                    FROM idempotency_record
                    WHERE scope_key = ? AND operation = ? AND command_id = ?
                    """,
                    (rs, row) ->
                        new Entry(
                            rs.getString("request_digest"),
                            rs.getObject("resource_ref", UUID.class),
                            rs.getLong("result_publication_version"),
                            rs.getLong("result_version")),
                    actorRef.toString(),
                    OPERATION,
                    commandId)
                .stream()
                .findFirst());
  }

  @Override
  public boolean record(UUID actorRef, UUID commandId, Entry entry) {
    return run(
        "store_record_command",
        () ->
            jdbc.update(
                    """
                    INSERT INTO idempotency_record (scope_key, operation, command_id,
                      request_digest, resource_ref, result_publication_version, result_version)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (scope_key, operation, command_id) DO NOTHING
                    """,
                    actorRef.toString(),
                    OPERATION,
                    commandId,
                    entry.requestDigest(),
                    entry.workRef(),
                    entry.publicationVersion(),
                    entry.version())
                == 1);
  }

  @Override
  public List<Work> published(UUID parishRef, Position after, int limit) {
    var sql = new StringBuilder("SELECT " + COLUMNS + " FROM public_work ");
    sql.append("WHERE published_at IS NOT NULL");
    var args = new ArrayList<>();
    if (parishRef != null) {
      sql.append(" AND parish_ref = ?");
      args.add(parishRef);
    }
    if (after != null) {
      sql.append(" AND (published_at, id) < (?, ?)");
      args.add(after.publishedAt().atOffset(ZoneOffset.UTC));
      args.add(after.workRef());
    }
    sql.append(" ORDER BY published_at DESC, id DESC LIMIT ?");
    args.add(limit);
    return run(
        "store_list_published",
        () -> jdbc.query(sql.toString(), (rs, row) -> work(rs), args.toArray()));
  }

  private static Work work(ResultSet rs) throws SQLException {
    var publishedAt = rs.getObject("published_at", OffsetDateTime.class);
    return new Work(
        rs.getObject("id", UUID.class),
        rs.getString("title"),
        rs.getObject("parish_ref", UUID.class),
        WorkStatus.valueOf(rs.getString("status")),
        publishedAt == null ? null : publishedAt.toInstant(),
        rs.getLong("publication_version"),
        rs.getLong("row_version"),
        rs.getObject("incident_ref", UUID.class));
  }

  private static <T> T run(String operation, Supplier<T> statement) {
    try {
      return statement.get();
    } catch (DataAccessException failure) {
      LOG.atError()
          .addKeyValue("operation", operation)
          .addKeyValue("error_code", "STORE_UNAVAILABLE")
          .log("work store failed: {}", failure.getClass().getSimpleName());
      throw new WorkStoreException(failure);
    }
  }
}
