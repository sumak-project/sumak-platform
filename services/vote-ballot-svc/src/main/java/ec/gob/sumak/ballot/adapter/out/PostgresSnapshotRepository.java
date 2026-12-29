package ec.gob.sumak.ballot.adapter.out;

import ec.gob.sumak.ballot.application.port.SnapshotRepository;
import ec.gob.sumak.ballot.domain.BallotOptionSnapshot;
import ec.gob.sumak.ballot.domain.BallotProcessSnapshot;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/** {@code ballot_process_snapshot} and {@code ballot_option_snapshot} over sumak_vote_ballot. */
public final class PostgresSnapshotRepository implements SnapshotRepository {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresSnapshotRepository.class);

  private final JdbcTemplate jdbc;

  public PostgresSnapshotRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<BallotProcessSnapshot> find(UUID processId) {
    return Statements.run(
        LOG,
        "store_find_snapshot",
        () -> {
          var options =
              jdbc.query(
                  """
                  SELECT option_ref, territory_ref FROM ballot_option_snapshot
                  WHERE process_id = ? ORDER BY option_ref
                  """,
                  (rs, row) ->
                      new BallotOptionSnapshot(
                          rs.getObject("option_ref", UUID.class),
                          rs.getObject("territory_ref", UUID.class)),
                  processId);
          return jdbc
              .query(
                  """
                  SELECT process_id, rule_version, protocol_version, public_key, snapshot_hash,
                         signature, opens_at, closes_at
                  FROM ballot_process_snapshot WHERE process_id = ?
                  """,
                  (rs, row) ->
                      BallotProcessSnapshot.install(
                          rs.getObject("process_id", UUID.class),
                          rs.getString("rule_version"),
                          rs.getString("protocol_version"),
                          rs.getBytes("public_key"),
                          rs.getString("snapshot_hash"),
                          rs.getBytes("signature"),
                          rs.getObject("opens_at", OffsetDateTime.class).toInstant(),
                          rs.getObject("closes_at", OffsetDateTime.class).toInstant(),
                          options),
                  processId)
              .stream()
              .findFirst();
        });
  }

  /**
   * The insert waits for a concurrent installer of the same process and then reports no new row.
   */
  @Override
  public boolean addIfAbsent(BallotProcessSnapshot snapshot) {
    return Statements.run(
        LOG,
        "store_add_snapshot",
        () -> {
          int inserted =
              jdbc.update(
                  """
                  INSERT INTO ballot_process_snapshot (process_id, rule_version, protocol_version,
                    public_key, snapshot_hash, signature, opens_at, closes_at, state)
                  VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'READY')
                  ON CONFLICT (process_id) DO NOTHING
                  """,
                  snapshot.processId(),
                  snapshot.ruleVersion(),
                  snapshot.protocolVersion(),
                  snapshot.publicKey(),
                  snapshot.snapshotHash(),
                  snapshot.signature(),
                  Statements.utc(snapshot.opensAt()),
                  Statements.utc(snapshot.closesAt()));
          if (inserted == 0) {
            return false;
          }
          jdbc.batchUpdate(
              "INSERT INTO ballot_option_snapshot (process_id, option_ref, territory_ref)"
                  + " VALUES (?, ?, ?)",
              snapshot.options(),
              snapshot.options().size(),
              (statement, option) -> {
                statement.setObject(1, snapshot.processId());
                statement.setObject(2, option.optionRef());
                statement.setObject(3, option.territoryRef());
              });
          return true;
        });
  }
}
