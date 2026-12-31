package ec.gob.sumak.works.adapter.out;

import ec.gob.sumak.works.application.port.CommandLog;
import ec.gob.sumak.works.application.port.PublishedWorks;
import ec.gob.sumak.works.application.port.WorkRepository;
import ec.gob.sumak.works.application.port.WorkStoreException;
import ec.gob.sumak.works.domain.Work;
import ec.gob.sumak.works.domain.WorkProfile;
import ec.gob.sumak.works.domain.WorkStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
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
  private static final String COLUMNS =
      "id, title, parish_ref, status, published_at, publication_version, row_version, incident_ref,"
          + " cup, description, title_ki, description_ki, program_ref, budget_line_ref, sector_ref,"
          + " sector_name, sector_name_ki, category_name, category_name_ki, work_type, fiscal_year,"
          + " planned_start, planned_end, planned_amount, physical_progress, financial_progress,"
          + " supervisor_name, phase, carryover";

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
  public void insert(Work draft, UUID actorRef) {
    var p = draft.profile();
    run(
        "store_insert_work",
        () -> {
          jdbc.update(
              """
              INSERT INTO public_work
                (id, cup, title, title_ki, description, description_ki, program_ref,
                 budget_line_ref, parish_ref, sector_ref, sector_name, sector_name_ki,
                 category_name, category_name_ki, work_type, fiscal_year, planned_start,
                 planned_end, planned_amount, physical_progress, financial_progress, status,
                 supervisor_name, phase, carryover, row_version)
              VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
              """,
              draft.id(),
              p.cup(),
              draft.title(),
              p.titleKi(),
              p.description(),
              p.descriptionKi(),
              p.programRef(),
              p.budgetLineRef(),
              draft.parishRef(),
              p.sectorRef(),
              p.sectorName(),
              p.sectorNameKi(),
              p.categoryName(),
              p.categoryNameKi(),
              p.workType(),
              p.fiscalYear(),
              p.plannedStart(),
              p.plannedEnd(),
              p.plannedAmount(),
              p.physicalProgress(),
              p.financialProgress(),
              draft.status().name(),
              p.supervisorName(),
              p.phase(),
              p.carryover(),
              draft.version());
          return history(draft.id(), null, draft.status().name(), "CREATED", actorRef);
        });
  }

  @Override
  public void saveChange(Work previous, Work changed, UUID actorRef, String reason) {
    var p = changed.profile();
    run(
        "store_save_change",
        () -> {
          jdbc.update(
              """
              UPDATE public_work
              SET cup = ?, title = ?, title_ki = ?, description = ?, description_ki = ?,
                  program_ref = ?, budget_line_ref = ?, parish_ref = ?, sector_ref = ?,
                  sector_name = ?, sector_name_ki = ?, category_name = ?, category_name_ki = ?,
                  work_type = ?, fiscal_year = ?, planned_start = ?, planned_end = ?,
                  planned_amount = ?, physical_progress = ?, financial_progress = ?, status = ?,
                  supervisor_name = ?, phase = ?, carryover = ?, row_version = ?, updated_at = now()
              WHERE id = ?
              """,
              p.cup(),
              changed.title(),
              p.titleKi(),
              p.description(),
              p.descriptionKi(),
              p.programRef(),
              p.budgetLineRef(),
              changed.parishRef(),
              p.sectorRef(),
              p.sectorName(),
              p.sectorNameKi(),
              p.categoryName(),
              p.categoryNameKi(),
              p.workType(),
              p.fiscalYear(),
              p.plannedStart(),
              p.plannedEnd(),
              p.plannedAmount(),
              p.physicalProgress(),
              p.financialProgress(),
              changed.status().name(),
              p.supervisorName(),
              p.phase(),
              p.carryover(),
              changed.version(),
              changed.id());
          if (previous.status() != changed.status()) {
            history(
                changed.id(), previous.status().name(), changed.status().name(), reason, actorRef);
          }
          return 1;
        });
  }

  @Override
  public boolean cupInUse(String cup, UUID exceptWorkRef) {
    return run(
        "store_cup_in_use",
        () ->
            Boolean.TRUE.equals(
                jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM public_work WHERE cup = ?"
                        + " AND (?::uuid IS NULL OR id <> ?::uuid))",
                    Boolean.class,
                    cup,
                    exceptWorkRef,
                    exceptWorkRef)));
  }

  private int history(UUID workId, String previous, String next, String reason, UUID actor) {
    return jdbc.update(
        """
        INSERT INTO work_status_history
          (id, work_id, previous_status, new_status, reason, actor_ref, occurred_at)
        VALUES (?, ?, ?, ?, ?, ?, now())
        """,
        UUID.randomUUID(),
        workId,
        previous,
        next,
        reason,
        actor);
  }

  @Override
  public Optional<Entry> find(UUID actorRef, String operation, UUID commandId) {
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
                    operation,
                    commandId)
                .stream()
                .findFirst());
  }

  @Override
  public boolean record(UUID actorRef, String operation, UUID commandId, Entry entry) {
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
                    operation,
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
        rs.getObject("incident_ref", UUID.class),
        new WorkProfile(
            rs.getString("cup"),
            rs.getString("description"),
            rs.getString("title_ki"),
            rs.getString("description_ki"),
            rs.getObject("program_ref", UUID.class),
            rs.getObject("budget_line_ref", UUID.class),
            rs.getObject("sector_ref", UUID.class),
            rs.getString("sector_name"),
            rs.getString("sector_name_ki"),
            rs.getString("category_name"),
            rs.getString("category_name_ki"),
            rs.getString("work_type"),
            rs.getInt("fiscal_year"),
            rs.getObject("planned_start", LocalDate.class),
            rs.getObject("planned_end", LocalDate.class),
            rs.getBigDecimal("planned_amount"),
            rs.getBigDecimal("physical_progress"),
            rs.getBigDecimal("financial_progress"),
            rs.getString("supervisor_name"),
            rs.getInt("phase"),
            rs.getBoolean("carryover")));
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
