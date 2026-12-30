package ec.gob.sumak.voteeligibility.adapter.out;

import ec.gob.sumak.voteeligibility.application.port.VoteProcessRepository;
import ec.gob.sumak.voteeligibility.domain.VoteOption;
import ec.gob.sumak.voteeligibility.domain.VoteProcess;
import ec.gob.sumak.voteeligibility.domain.VoteProcessStatus;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/** {@code vote_process} and {@code vote_option} over {@code sumak_vote_eligibility}. */
public final class PostgresVoteProcessRepository implements VoteProcessRepository {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresVoteProcessRepository.class);

  private final JdbcTemplate jdbc;

  public PostgresVoteProcessRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<VoteProcess> findById(UUID id) {
    return Statements.run(
        LOG,
        "store_find_vote_process",
        () -> {
          var options = options(id);
          return jdbc
              .query(
                  """
                  SELECT id, title, opens_at, closes_at, status, rule_ref, protocol_version,
                    territory_version_ref, created_at, updated_at, row_version, snapshot_hash
                  FROM vote_process WHERE id = ?
                  """,
                  (rs, row) ->
                      VoteProcess.restore(
                          rs.getObject("id", UUID.class),
                          rs.getString("title"),
                          rs.getObject("opens_at", OffsetDateTime.class).toInstant(),
                          rs.getObject("closes_at", OffsetDateTime.class).toInstant(),
                          VoteProcessStatus.valueOf(rs.getString("status")),
                          rs.getObject("rule_ref", UUID.class),
                          rs.getString("protocol_version"),
                          rs.getObject("territory_version_ref", UUID.class),
                          options,
                          rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                          rs.getObject("updated_at", OffsetDateTime.class).toInstant(),
                          rs.getLong("row_version"),
                          rs.getString("snapshot_hash")),
                  id)
              .stream()
              .findFirst();
        });
  }

  private List<VoteOption> options(UUID processId) {
    return jdbc.query(
        """
        SELECT id, program_ref, parish_ref, display_label, enabled, created_at, updated_at
        FROM vote_option WHERE process_id = ? ORDER BY created_at, id
        """,
        (rs, row) ->
            VoteOption.restore(
                rs.getObject("id", UUID.class),
                rs.getObject("program_ref", UUID.class),
                rs.getObject("parish_ref", UUID.class),
                rs.getString("display_label"),
                rs.getBoolean("enabled"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant()),
        processId);
  }

  /** Runs inside the use case transaction: process and options commit together. */
  @Override
  public void add(VoteProcess p) {
    Statements.run(
        LOG,
        "store_add_vote_process",
        () -> {
          jdbc.update(
              """
              INSERT INTO vote_process (id, title, opens_at, closes_at, status, rule_ref,
                protocol_version, territory_version_ref, created_at, updated_at, row_version, snapshot_hash)
              VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
              """,
              p.id(),
              p.title(),
              Statements.utc(p.opensAt()),
              Statements.utc(p.closesAt()),
              p.status().name(),
              p.ruleRef(),
              p.protocolVersion(),
              p.territoryVersionRef().orElse(null),
              Statements.utc(p.createdAt()),
              Statements.utc(p.updatedAt()),
              p.rowVersion(),
              p.snapshotHash().orElse(null));
          for (var o : p.options()) {
            jdbc.update(
                """
                INSERT INTO vote_option (id, process_id, program_ref, parish_ref, display_label,
                  enabled, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                o.id(),
                p.id(),
                o.programRef(),
                o.parishRef().orElse(null),
                o.displayLabel(),
                o.enabled(),
                Statements.utc(o.createdAt()),
                Statements.utc(o.updatedAt()));
          }
          return null;
        });
    LOG.atDebug()
        .addKeyValue("operation", "store_add_vote_process")
        .log("vote process {} added", p.id());
  }

  /** Optimistic update: the row is changed only while it is still at the expected version. */
  @Override
  public boolean update(VoteProcess p, long expectedRowVersion) {
    int rows =
        Statements.run(
            LOG,
            "store_update_vote_process",
            () ->
                jdbc.update(
                    """
                    UPDATE vote_process
                    SET status = ?, snapshot_hash = ?, updated_at = ?, row_version = ?
                    WHERE id = ? AND row_version = ?
                    """,
                    p.status().name(),
                    p.snapshotHash().orElse(null),
                    Statements.utc(p.updatedAt()),
                    p.rowVersion(),
                    p.id(),
                    expectedRowVersion));
    LOG.atDebug()
        .addKeyValue("operation", "store_update_vote_process")
        .log("vote process {} updated={}", p.id(), rows == 1);
    return rows == 1;
  }
}
