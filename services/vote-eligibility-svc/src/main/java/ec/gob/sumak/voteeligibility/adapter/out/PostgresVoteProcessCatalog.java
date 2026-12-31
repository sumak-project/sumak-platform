package ec.gob.sumak.voteeligibility.adapter.out;

import ec.gob.sumak.voteeligibility.application.port.VoteProcessCatalog;
import ec.gob.sumak.voteeligibility.domain.VoteProcess;
import ec.gob.sumak.voteeligibility.domain.VoteProcessStatus;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/** Read adapter of the vote processes with their content. */
public final class PostgresVoteProcessCatalog implements VoteProcessCatalog {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresVoteProcessCatalog.class);

  private final VoteProcessRows rows;

  public PostgresVoteProcessCatalog(JdbcTemplate jdbc) {
    this.rows = new VoteProcessRows(jdbc);
  }

  @Override
  public List<VoteProcess> list(Optional<VoteProcessStatus> status) {
    return Statements.run(
        LOG,
        "store_list_vote_processes",
        () ->
            status
                .map(s -> rows.load("WHERE status = ?", s.name()))
                .orElseGet(() -> rows.load("")));
  }

  @Override
  public Optional<VoteProcess> find(UUID id) {
    return Statements.run(
        LOG, "store_find_vote_process", () -> rows.load("WHERE id = ?", id).stream().findFirst());
  }
}
