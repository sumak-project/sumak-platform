package ec.gob.sumak.votetally.adapter.out;

import ec.gob.sumak.votetally.application.port.TallyRunRepository;
import ec.gob.sumak.votetally.domain.TallyRun;
import ec.gob.sumak.votetally.domain.TallyStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/** {@code vote_tally_run} over {@code sumak_vote_tally}. */
public final class PostgresTallyRunRepository implements TallyRunRepository {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresTallyRunRepository.class);
  private static final String COLUMNS =
      """
      id, process_ref, seal_version, input_set_hash, status, started_at, completed_at,
      ballot_count, algorithm_version, error_code, created_at, updated_at, row_version
      """;

  private final JdbcTemplate jdbc;

  public PostgresTallyRunRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<TallyRun> findById(UUID id) {
    return Statements.run(
        LOG,
        "store_find_tally_run",
        () ->
            jdbc
                .query(
                    "SELECT " + COLUMNS + " FROM vote_tally_run WHERE id = ?",
                    (rs, row) -> map(rs),
                    id)
                .stream()
                .findFirst());
  }

  @Override
  public Optional<TallyRun> findByNaturalKey(
      UUID processRef, int sealVersion, String algorithmVersion) {
    return Statements.run(
        LOG,
        "store_find_tally_run_by_key",
        () ->
            jdbc
                .query(
                    "SELECT "
                        + COLUMNS
                        + " FROM vote_tally_run WHERE process_ref = ? AND seal_version = ?"
                        + " AND algorithm_version = ?",
                    (rs, row) -> map(rs),
                    processRef,
                    sealVersion,
                    algorithmVersion)
                .stream()
                .findFirst());
  }

  /** The insert waits for a concurrent holder of the same key and then reports no new row. */
  @Override
  public boolean add(TallyRun run) {
    int inserted =
        Statements.run(
            LOG,
            "store_add_tally_run",
            () ->
                jdbc.update(
                    "INSERT INTO vote_tally_run ("
                        + COLUMNS
                        + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
                        + " ON CONFLICT (process_ref, seal_version, algorithm_version) DO NOTHING",
                    run.id(),
                    run.processRef(),
                    run.sealVersion(),
                    run.inputSetHash(),
                    run.status().name(),
                    Statements.utc(run.startedAt()),
                    run.completedAt().map(Statements::utc).orElse(null),
                    run.ballotCount(),
                    run.algorithmVersion(),
                    run.errorCode().orElse(null),
                    Statements.utc(run.createdAt()),
                    Statements.utc(run.updatedAt()),
                    run.rowVersion()));
    LOG.atDebug()
        .addKeyValue("operation", "store_add_tally_run")
        .log("tally run {} insert result {}", run.id(), inserted);
    return inserted == 1;
  }

  private static TallyRun map(ResultSet rs) throws SQLException {
    var completed = rs.getObject("completed_at", OffsetDateTime.class);
    return TallyRun.restore(
        rs.getObject("id", UUID.class),
        rs.getObject("process_ref", UUID.class),
        rs.getInt("seal_version"),
        rs.getString("input_set_hash"),
        TallyStatus.valueOf(rs.getString("status")),
        rs.getObject("started_at", OffsetDateTime.class).toInstant(),
        completed == null ? null : completed.toInstant(),
        rs.getLong("ballot_count"),
        rs.getString("algorithm_version"),
        rs.getString("error_code"),
        rs.getObject("created_at", OffsetDateTime.class).toInstant(),
        rs.getObject("updated_at", OffsetDateTime.class).toInstant(),
        rs.getLong("row_version"));
  }
}
