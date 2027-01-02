package ec.gob.sumak.ballot.adapter.out;

import ec.gob.sumak.ballot.application.port.SnapshotRepository;
import ec.gob.sumak.ballot.domain.BallotOptionSnapshot;
import ec.gob.sumak.ballot.domain.BallotProcessSnapshot;
import ec.gob.sumak.ballot.domain.BallotSetSealedException;
import ec.gob.sumak.ballot.domain.SnapshotState;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/** {@code ballot_process_snapshot} and {@code ballot_option_snapshot} over sumak_vote_ballot. */
public final class PostgresSnapshotRepository implements SnapshotRepository {

  private final JdbcTemplate jdbc;
  private final StoreGuard guard = new StoreGuard(LoggerFactory.getLogger(getClass()));

  public PostgresSnapshotRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<BallotProcessSnapshot> find(UUID processId) {
    return guard.call("store_find_snapshot", () -> read(processId, ""));
  }

  /**
   * {@code FOR UPDATE} is the local lock: it conflicts with the key-share lock of ballot inserts.
   */
  @Override
  public Optional<BallotProcessSnapshot> findForUpdate(UUID processId) {
    return guard.call("store_lock_snapshot", () -> read(processId, " FOR UPDATE"));
  }

  @Override
  public void markSealed(BallotProcessSnapshot sealed) {
    guard.call(
        "store_mark_sealed",
        () -> {
          int updated =
              jdbc.update(
                  "UPDATE ballot_process_snapshot SET state = 'SEALED', sealed_version = ?"
                      + " WHERE process_id = ? AND state <> 'SEALED'",
                  sealed.sealedVersion(),
                  sealed.processId());
          if (updated != 1) {
            throw new BallotSetSealedException();
          }
          return updated;
        });
  }

  private Optional<BallotProcessSnapshot> read(UUID processId, String lock) {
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
                   signature, opens_at, closes_at, state, sealed_version
            FROM ballot_process_snapshot WHERE process_id = ?
            """
                + lock,
            (rs, row) ->
                BallotProcessSnapshot.restore(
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
                    SnapshotState.valueOf(rs.getString("state")),
                    rs.getObject("sealed_version", Integer.class)),
            processId)
        .stream()
        .findFirst();
  }

  /**
   * The insert waits for a concurrent installer of the same process and then reports no new row.
   */
  @Override
  public boolean addIfAbsent(BallotProcessSnapshot snapshot) {
    return guard.call(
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
                  snapshot.opensAt().atOffset(ZoneOffset.UTC),
                  snapshot.closesAt().atOffset(ZoneOffset.UTC));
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
