package ec.gob.sumak.voteeligibility.adapter.out;

import ec.gob.sumak.voteeligibility.application.port.VoteProcessRepository;
import ec.gob.sumak.voteeligibility.domain.VoteOption;
import ec.gob.sumak.voteeligibility.domain.VoteProcess;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/** {@code vote_process} and {@code vote_option} over {@code sumak_vote_eligibility}. */
public final class PostgresVoteProcessRepository implements VoteProcessRepository {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresVoteProcessRepository.class);

  private final JdbcTemplate jdbc;
  private final VoteProcessRows rows;

  public PostgresVoteProcessRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
    this.rows = new VoteProcessRows(jdbc);
  }

  @Override
  public Optional<VoteProcess> findById(UUID id) {
    return Statements.run(
        LOG, "store_find_vote_process", () -> rows.load("WHERE id = ?", id).stream().findFirst());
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
  protocol_version, territory_version_ref, created_at, updated_at, row_version, snapshot_hash,
  title_ki, description_es, description_ki)
VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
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
              p.snapshotHash().orElse(null),
              p.text().titleKi(),
              p.text().descriptionEs(),
              p.text().descriptionKi());
          p.options().forEach(o -> insertOption(p, o));
          return null;
        });
    LOG.atDebug()
        .addKeyValue("operation", "store_add_vote_process")
        .log("vote process {} added", p.id());
  }

  private void insertOption(VoteProcess p, VoteOption o) {
    var pr = o.presentation();
    jdbc.update(
        """
        INSERT INTO vote_option (id, process_id, program_ref, parish_ref, display_label,
          enabled, created_at, updated_at, position, label_ki, description_es, description_ki,
          icon, tint, audio_seconds)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        ON CONFLICT (id) DO UPDATE SET parish_ref = EXCLUDED.parish_ref,
          display_label = EXCLUDED.display_label, enabled = EXCLUDED.enabled,
          updated_at = EXCLUDED.updated_at, position = EXCLUDED.position,
          label_ki = EXCLUDED.label_ki, description_es = EXCLUDED.description_es,
          description_ki = EXCLUDED.description_ki, icon = EXCLUDED.icon, tint = EXCLUDED.tint,
          audio_seconds = EXCLUDED.audio_seconds
        """,
        o.id(),
        p.id(),
        o.programRef(),
        o.parishRef().orElse(null),
        o.displayLabel(),
        o.enabled(),
        Statements.utc(o.createdAt()),
        Statements.utc(o.updatedAt()),
        o.position(),
        pr.labelKi(),
        pr.descriptionEs(),
        pr.descriptionKi(),
        pr.icon(),
        pr.tint() == null ? null : pr.tint().name(),
        pr.audioSeconds());
    jdbc.update("DELETE FROM vote_option_project WHERE option_id = ?", o.id());
    int position = 0;
    for (var project : o.projects()) {
      jdbc.update(
          """
          INSERT INTO vote_option_project (id, option_id, position, name_es, name_ki,
            duration_value, duration_unit, cost_usd, created_at, updated_at)
          VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
          """,
          project.id(),
          o.id(),
          position++,
          project.name(),
          project.nameKi().orElse(null),
          project.durationValue(),
          project.durationUnit().name(),
          project.costUsd(),
          Statements.utc(o.updatedAt()),
          Statements.utc(o.updatedAt()));
    }
  }

  /**
   * Optimistic update of everything that can change after creation: status, hash, text, window and
   * the options with their projects. The process row is changed only while it is still at the
   * expected version; when it is not, nothing is written. Runs inside the use case transaction.
   */
  @Override
  public boolean update(VoteProcess p, long expectedRowVersion) {
    return Statements.run(
        LOG,
        "store_update_vote_process",
        () -> {
          int changed =
              jdbc.update(
                  """
                  UPDATE vote_process
                  SET title = ?, title_ki = ?, description_es = ?, description_ki = ?,
                    opens_at = ?, closes_at = ?, status = ?, snapshot_hash = ?, updated_at = ?,
                    row_version = ?
                  WHERE id = ? AND row_version = ?
                  """,
                  p.title(),
                  p.text().titleKi(),
                  p.text().descriptionEs(),
                  p.text().descriptionKi(),
                  Statements.utc(p.opensAt()),
                  Statements.utc(p.closesAt()),
                  p.status().name(),
                  p.snapshotHash().orElse(null),
                  Statements.utc(p.updatedAt()),
                  p.rowVersion(),
                  p.id(),
                  expectedRowVersion);
          if (changed == 1) {
            p.options().forEach(o -> insertOption(p, o));
          }
          LOG.atDebug()
              .addKeyValue("operation", "store_update_vote_process")
              .log("vote process {} updated={}", p.id(), changed == 1);
          return changed == 1;
        });
  }
}
