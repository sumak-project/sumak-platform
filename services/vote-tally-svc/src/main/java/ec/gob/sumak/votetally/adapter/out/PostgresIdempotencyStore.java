package ec.gob.sumak.votetally.adapter.out;

import ec.gob.sumak.votetally.application.port.IdempotencyEntry;
import ec.gob.sumak.votetally.application.port.IdempotencyStore;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/** Command deduplication over {@code idempotency_record} of {@code sumak_vote_tally}. */
public final class PostgresIdempotencyStore implements IdempotencyStore {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresIdempotencyStore.class);
  private static final String SELECT_BY_KEY =
      "SELECT scope_key, operation, command_id, request_digest, resource_ref"
          + " FROM idempotency_record WHERE scope_key = ? AND operation = ? AND command_id = ?";
  private static final String INSERT_ONCE =
      "INSERT INTO idempotency_record"
          + " (scope_key, operation, command_id, request_digest, resource_ref, status)"
          + " VALUES (?, ?, ?, ?, ?, 'COMPLETED')"
          + " ON CONFLICT (scope_key, operation, command_id) DO NOTHING";
  private static final RowMapper<IdempotencyEntry> ENTRY = PostgresIdempotencyStore::toEntry;

  private final JdbcTemplate jdbc;

  public PostgresIdempotencyStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  private static IdempotencyEntry toEntry(ResultSet row, int index) throws SQLException {
    return new IdempotencyEntry(
        row.getString(1),
        row.getString(2),
        row.getObject(3, UUID.class),
        row.getString(4),
        row.getObject(5, UUID.class));
  }

  @Override
  public Optional<IdempotencyEntry> find(String scopeKey, String operation, UUID commandId) {
    var found =
        Statements.run(
            LOG,
            "store_find_idempotency",
            () -> jdbc.query(SELECT_BY_KEY, ENTRY, scopeKey, operation, commandId));
    return found.stream().findFirst();
  }

  /** The insert waits for a concurrent holder of the same key and then reports no new row. */
  @Override
  public boolean register(IdempotencyEntry entry) {
    var inserted =
        Statements.run(
            LOG,
            "store_register_idempotency",
            () ->
                jdbc.update(
                    INSERT_ONCE,
                    entry.scopeKey(),
                    entry.operation(),
                    entry.commandId(),
                    entry.requestDigest(),
                    entry.resourceRef()));
    return inserted > 0;
  }
}
