package ec.gob.sumak.ballot.adapter.out;

import ec.gob.sumak.ballot.application.port.BallotSetReader;
import java.util.UUID;
import java.util.function.Consumer;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/** Streams {@code anonymous_ballot.ballot_digest} of a process ordered by the random ballot id. */
public final class PostgresBallotSetReader implements BallotSetReader {
  private final JdbcTemplate jdbc;
  private final StoreGuard guard = new StoreGuard(LoggerFactory.getLogger(getClass()));

  public PostgresBallotSetReader(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void forEachDigest(UUID processId, Consumer<byte[]> sink) {
    guard.call(
        "store_read_ballot_set",
        () -> {
          jdbc.query(
              "SELECT ballot_digest FROM anonymous_ballot WHERE process_id = ? ORDER BY id",
              rs -> {
                sink.accept(rs.getBytes(1));
              },
              processId);
          return null;
        });
  }
}
