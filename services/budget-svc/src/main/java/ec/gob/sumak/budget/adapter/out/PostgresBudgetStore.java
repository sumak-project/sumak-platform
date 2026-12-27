package ec.gob.sumak.budget.adapter.out;

import ec.gob.sumak.budget.application.port.BudgetLines;
import ec.gob.sumak.budget.application.port.BudgetStoreException;
import ec.gob.sumak.budget.application.port.BudgetVersions;
import ec.gob.sumak.budget.application.port.ClassifierCatalog;
import ec.gob.sumak.budget.application.port.CommandLog;
import ec.gob.sumak.budget.application.port.FiscalYears;
import ec.gob.sumak.budget.application.port.FundingSources;
import ec.gob.sumak.budget.application.port.Programs;
import ec.gob.sumak.budget.application.port.PublishedBudget;
import ec.gob.sumak.budget.application.port.PublishedBudgets;
import ec.gob.sumak.budget.domain.BudgetLine;
import ec.gob.sumak.budget.domain.BudgetProgram;
import ec.gob.sumak.budget.domain.BudgetVersion;
import ec.gob.sumak.budget.domain.BudgetVersionStatus;
import ec.gob.sumak.budget.domain.FiscalYear;
import ec.gob.sumak.budget.domain.FiscalYearStatus;
import ec.gob.sumak.budget.domain.FundingKind;
import ec.gob.sumak.budget.domain.FundingSource;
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

/**
 * The budget write model, idempotency records and published read over {@code sumak_budget_write}.
 */
public final class PostgresBudgetStore
    implements FiscalYears,
        BudgetVersions,
        Programs,
        FundingSources,
        ClassifierCatalog,
        BudgetLines,
        CommandLog,
        PublishedBudgets {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresBudgetStore.class);
  private static final String VERSION_COLUMNS =
      "id, fiscal_year_id, version, status, published_at, row_version";

  private final JdbcTemplate jdbc;

  public PostgresBudgetStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<FiscalYear> lockYear(UUID id) {
    return run(
        "store_lock_fiscal_year",
        () ->
            jdbc
                .query(
                    "SELECT id, year, starts_on, ends_on, status, row_version FROM fiscal_year"
                        + " WHERE id = ? FOR UPDATE",
                    (rs, row) ->
                        new FiscalYear(
                            rs.getObject("id", UUID.class),
                            rs.getInt("year"),
                            rs.getObject("starts_on", java.time.LocalDate.class),
                            rs.getObject("ends_on", java.time.LocalDate.class),
                            FiscalYearStatus.valueOf(rs.getString("status")),
                            rs.getLong("row_version")),
                    id)
                .stream()
                .findFirst());
  }

  @Override
  public boolean insert(FiscalYear year) {
    return run(
        "store_insert_fiscal_year",
        () ->
            jdbc.update(
                    """
                    INSERT INTO fiscal_year (id, year, starts_on, ends_on, status, row_version)
                    VALUES (?, ?, ?, ?, ?, ?)
                    ON CONFLICT (year) DO NOTHING
                    """,
                    year.id(),
                    year.year(),
                    year.startsOn(),
                    year.endsOn(),
                    year.status().name(),
                    year.version())
                == 1);
  }

  @Override
  public void saveClosed(FiscalYear closed) {
    run(
        "store_close_fiscal_year",
        () ->
            jdbc.update(
                "UPDATE fiscal_year SET status = ?, row_version = ?, updated_at = now()"
                    + " WHERE id = ?",
                closed.status().name(),
                closed.version(),
                closed.id()));
  }

  @Override
  public Optional<BudgetVersion> lockVersion(UUID id) {
    return run(
        "store_lock_budget_version",
        () ->
            jdbc
                .query(
                    "SELECT " + VERSION_COLUMNS + " FROM budget_version WHERE id = ? FOR UPDATE",
                    (rs, row) -> version(rs),
                    id)
                .stream()
                .findFirst());
  }

  @Override
  public int nextNumber(UUID fiscalYearId) {
    return run(
        "store_next_version_number",
        () ->
            jdbc.queryForObject(
                "SELECT COALESCE(MAX(version), 0) + 1 FROM budget_version"
                    + " WHERE fiscal_year_id = ?",
                Integer.class,
                fiscalYearId));
  }

  @Override
  public void insert(BudgetVersion version) {
    run(
        "store_insert_budget_version",
        () ->
            jdbc.update(
                "INSERT INTO budget_version (id, fiscal_year_id, version, status, row_version)"
                    + " VALUES (?, ?, ?, ?, ?)",
                version.id(),
                version.fiscalYearId(),
                version.number(),
                version.status().name(),
                version.version()));
  }

  @Override
  public void savePublication(BudgetVersion published, UUID actorRef) {
    var at = published.publishedAt().atOffset(ZoneOffset.UTC);
    run(
        "store_save_publication",
        () ->
            jdbc.update(
                """
                UPDATE budget_version
                SET status = ?, published_at = ?, approved_by_ref = ?, row_version = ?,
                    updated_at = ?
                WHERE id = ?
                """,
                published.status().name(),
                at,
                actorRef,
                published.version(),
                at,
                published.id()));
  }

  @Override
  public Optional<BudgetProgram> findProgram(UUID id) {
    return run(
        "store_find_program",
        () ->
            jdbc
                .query(
                    "SELECT id, fiscal_year_id, code, name, description, parish_ref"
                        + " FROM budget_program WHERE id = ?",
                    (rs, row) ->
                        new BudgetProgram(
                            rs.getObject("id", UUID.class),
                            rs.getObject("fiscal_year_id", UUID.class),
                            rs.getString("code"),
                            rs.getString("name"),
                            rs.getString("description"),
                            rs.getObject("parish_ref", UUID.class)),
                    id)
                .stream()
                .findFirst());
  }

  @Override
  public boolean insert(BudgetProgram program) {
    return run(
        "store_insert_program",
        () ->
            jdbc.update(
                    """
                    INSERT INTO budget_program
                      (id, fiscal_year_id, code, name, description, parish_ref)
                    VALUES (?, ?, ?, ?, ?, ?)
                    ON CONFLICT (fiscal_year_id, code) DO NOTHING
                    """,
                    program.id(),
                    program.fiscalYearId(),
                    program.code(),
                    program.name(),
                    program.description(),
                    program.parishRef())
                == 1);
  }

  @Override
  public Optional<FundingSource> findSource(UUID id) {
    return run(
        "store_find_funding_source",
        () ->
            jdbc
                .query(
                    "SELECT id, fiscal_year_id, code, name, kind, estimated_amount"
                        + " FROM funding_source WHERE id = ?",
                    (rs, row) ->
                        new FundingSource(
                            rs.getObject("id", UUID.class),
                            rs.getObject("fiscal_year_id", UUID.class),
                            rs.getString("code"),
                            rs.getString("name"),
                            FundingKind.valueOf(rs.getString("kind")),
                            rs.getBigDecimal("estimated_amount")),
                    id)
                .stream()
                .findFirst());
  }

  @Override
  public boolean insert(FundingSource source) {
    return run(
        "store_insert_funding_source",
        () ->
            jdbc.update(
                    """
                    INSERT INTO funding_source
                      (id, fiscal_year_id, code, name, kind, estimated_amount)
                    VALUES (?, ?, ?, ?, ?, ?)
                    ON CONFLICT (fiscal_year_id, code) DO NOTHING
                    """,
                    source.id(),
                    source.fiscalYearId(),
                    source.code(),
                    source.name(),
                    source.kind().name(),
                    source.estimatedAmount())
                == 1);
  }

  @Override
  public boolean exists(UUID classifierItemRef) {
    return run(
        "store_classifier_exists",
        () ->
            jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM budget_classifier_item WHERE id = ?)",
                Boolean.class,
                classifierItemRef));
  }

  @Override
  public boolean insert(BudgetLine line) {
    var a = line.amounts();
    return run(
        "store_insert_budget_line",
        () ->
            jdbc.update(
                    """
                    INSERT INTO budget_line
                      (id, budget_version_id, program_id, classifier_item_id, funding_source_id,
                       initial_amount, codified_amount, committed_amount, accrued_amount,
                       paid_amount)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (budget_version_id, program_id, classifier_item_id,
                                 funding_source_id) DO NOTHING
                    """,
                    line.id(),
                    line.budgetVersionId(),
                    line.programId(),
                    line.classifierItemId(),
                    line.fundingSourceId(),
                    a.initial(),
                    a.codified(),
                    a.committed(),
                    a.accrued(),
                    a.paid())
                == 1);
  }

  @Override
  public Optional<Entry> find(UUID actorRef, String operation, UUID commandId) {
    return run(
        "store_find_command",
        () ->
            jdbc
                .query(
                    """
                    SELECT request_digest, resource_ref, result_version, result_sequence
                    FROM idempotency_record
                    WHERE scope_key = ? AND operation = ? AND command_id = ?
                    """,
                    (rs, row) ->
                        new Entry(
                            rs.getString("request_digest"),
                            rs.getObject("resource_ref", UUID.class),
                            rs.getLong("result_version"),
                            rs.getLong("result_sequence")),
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
                      request_digest, resource_ref, result_version, result_sequence)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (scope_key, operation, command_id) DO NOTHING
                    """,
                    actorRef.toString(),
                    operation,
                    commandId,
                    entry.requestDigest(),
                    entry.resourceRef(),
                    entry.version(),
                    entry.sequence())
                == 1);
  }

  @Override
  public List<PublishedBudget> published(Integer year, Position after, int limit) {
    var sql =
        new StringBuilder(
            """
            SELECT v.id, y.year, v.version, v.published_at,
                   COALESCE(SUM(l.codified_amount), 0) AS total_codified,
                   COALESCE(SUM(l.committed_amount), 0) AS total_committed,
                   COALESCE(SUM(l.accrued_amount), 0) AS total_accrued,
                   COUNT(l.id) AS line_count
            FROM budget_version v
            JOIN fiscal_year y ON y.id = v.fiscal_year_id
            LEFT JOIN budget_line l ON l.budget_version_id = v.id
            WHERE v.published_at IS NOT NULL
            """);
    var args = new ArrayList<>();
    if (year != null) {
      sql.append(" AND y.year = ?");
      args.add(year);
    }
    if (after != null) {
      sql.append(" AND (v.published_at, v.id) < (?, ?)");
      args.add(after.publishedAt().atOffset(ZoneOffset.UTC));
      args.add(after.budgetVersionRef());
    }
    sql.append(
        " GROUP BY v.id, y.year, v.version, v.published_at"
            + " ORDER BY v.published_at DESC, v.id DESC LIMIT ?");
    args.add(limit);
    return run(
        "store_list_published",
        () ->
            jdbc.query(
                sql.toString(),
                (rs, row) ->
                    new PublishedBudget(
                        rs.getObject("id", UUID.class),
                        rs.getInt("year"),
                        rs.getLong("version"),
                        rs.getObject("published_at", OffsetDateTime.class).toInstant(),
                        rs.getBigDecimal("total_codified"),
                        rs.getBigDecimal("total_committed"),
                        rs.getBigDecimal("total_accrued"),
                        rs.getLong("line_count")),
                args.toArray()));
  }

  private static BudgetVersion version(ResultSet rs) throws SQLException {
    var publishedAt = rs.getObject("published_at", OffsetDateTime.class);
    return new BudgetVersion(
        rs.getObject("id", UUID.class),
        rs.getObject("fiscal_year_id", UUID.class),
        rs.getInt("version"),
        BudgetVersionStatus.valueOf(rs.getString("status")),
        publishedAt == null ? null : publishedAt.toInstant(),
        rs.getLong("row_version"));
  }

  private static <T> T run(String operation, Supplier<T> statement) {
    try {
      return statement.get();
    } catch (DataAccessException failure) {
      LOG.atError()
          .addKeyValue("operation", operation)
          .addKeyValue("error_code", "STORE_UNAVAILABLE")
          .log("budget store failed: {}", failure.getClass().getSimpleName());
      throw new BudgetStoreException(failure);
    }
  }
}
