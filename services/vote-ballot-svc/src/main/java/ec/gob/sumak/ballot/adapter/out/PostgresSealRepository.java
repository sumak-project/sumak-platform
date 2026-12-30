package ec.gob.sumak.ballot.adapter.out;

import ec.gob.sumak.ballot.application.port.SealRepository;
import ec.gob.sumak.ballot.domain.BallotSeal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/** {@code ballot_seal} over sumak_vote_ballot: insert and read only. */
public final class PostgresSealRepository implements SealRepository {
  private final JdbcTemplate jdbc;
  private final StoreGuard guard = new StoreGuard(LoggerFactory.getLogger(getClass()));

  public PostgresSealRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<BallotSeal> find(UUID processId) {
    return guard.call(
        "store_find_seal",
        () ->
            jdbc
                .query(
                    "SELECT process_id, seal_version, manifest_hash, ballot_count, signature,"
                        + " sealed_at FROM ballot_seal WHERE process_id = ?",
                    (rs, row) ->
                        new BallotSeal(
                            rs.getObject("process_id", UUID.class),
                            rs.getInt("seal_version"),
                            rs.getString("manifest_hash"),
                            rs.getLong("ballot_count"),
                            rs.getBytes("signature"),
                            rs.getObject("sealed_at", OffsetDateTime.class).toInstant()),
                    processId)
                .stream()
                .findFirst());
  }

  @Override
  public void add(BallotSeal seal) {
    guard.call(
        "store_add_seal",
        () ->
            jdbc.update(
                "INSERT INTO ballot_seal (process_id, seal_version, manifest_hash, ballot_count,"
                    + " signature, sealed_at) VALUES (?, ?, ?, ?, ?, ?)",
                seal.processId(),
                seal.sealVersion(),
                seal.manifestHash(),
                seal.ballotCount(),
                seal.signature(),
                seal.sealedAt().atOffset(ZoneOffset.UTC)));
  }
}
