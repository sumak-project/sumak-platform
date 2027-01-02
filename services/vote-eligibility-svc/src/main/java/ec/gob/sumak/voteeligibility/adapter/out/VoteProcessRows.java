package ec.gob.sumak.voteeligibility.adapter.out;

import ec.gob.sumak.voteeligibility.domain.DurationUnit;
import ec.gob.sumak.voteeligibility.domain.OptionPresentation;
import ec.gob.sumak.voteeligibility.domain.ProcessText;
import ec.gob.sumak.voteeligibility.domain.ProgramTint;
import ec.gob.sumak.voteeligibility.domain.VoteOption;
import ec.gob.sumak.voteeligibility.domain.VoteProcess;
import ec.gob.sumak.voteeligibility.domain.VoteProcessStatus;
import ec.gob.sumak.voteeligibility.domain.VoteProject;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Loads whole vote processes (options and projects included) from the PostgreSQL tables. */
final class VoteProcessRows {
  private final JdbcTemplate jdbc;

  VoteProcessRows(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /** Processes matching {@code where} (a fixed SQL fragment, never user text), newest first. */
  List<VoteProcess> load(String where, Object... args) {
    return jdbc.query(
        """
        SELECT id, title, title_ki, description_es, description_ki, opens_at, closes_at, status,
          rule_ref, protocol_version, territory_version_ref, created_at, updated_at, row_version,
          snapshot_hash
        FROM vote_process
        """
            + where
            + " ORDER BY opens_at DESC, id",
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
                options(rs.getObject("id", UUID.class)),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant(),
                rs.getLong("row_version"),
                rs.getString("snapshot_hash"),
                new ProcessText(
                    rs.getString("title_ki"),
                    rs.getString("description_es"),
                    rs.getString("description_ki"))),
        args);
  }

  private List<VoteOption> options(UUID processId) {
    return jdbc.query(
        """
        SELECT id, program_ref, parish_ref, display_label, enabled, position, label_ki,
          description_es, description_ki, icon, tint, audio_seconds, created_at, updated_at
        FROM vote_option WHERE process_id = ? ORDER BY position, created_at, id
        """,
        (rs, row) -> {
          var optionId = rs.getObject("id", UUID.class);
          var tint = rs.getString("tint");
          var audio = rs.getObject("audio_seconds", Integer.class);
          return VoteOption.restore(
              optionId,
              rs.getObject("program_ref", UUID.class),
              rs.getObject("parish_ref", UUID.class),
              rs.getString("display_label"),
              rs.getBoolean("enabled"),
              rs.getInt("position"),
              new OptionPresentation(
                  rs.getString("label_ki"),
                  rs.getString("description_es"),
                  rs.getString("description_ki"),
                  rs.getString("icon"),
                  tint == null ? null : ProgramTint.valueOf(tint),
                  audio),
              projects(optionId),
              rs.getObject("created_at", OffsetDateTime.class).toInstant(),
              rs.getObject("updated_at", OffsetDateTime.class).toInstant());
        },
        processId);
  }

  private List<VoteProject> projects(UUID optionId) {
    return jdbc.query(
        """
        SELECT id, name_es, name_ki, duration_value, duration_unit, cost_usd
        FROM vote_option_project WHERE option_id = ? ORDER BY position, created_at, id
        """,
        (rs, row) ->
            new VoteProject(
                rs.getObject("id", UUID.class),
                rs.getString("name_es"),
                rs.getString("name_ki"),
                rs.getBigDecimal("duration_value"),
                DurationUnit.valueOf(rs.getString("duration_unit")),
                rs.getBigDecimal("cost_usd")),
        optionId);
  }
}
