package ec.gob.sumak.ballot.adapter.out;

import ec.gob.sumak.ballot.application.port.IdempotencyEntry;
import ec.gob.sumak.ballot.application.port.IdempotencyStore;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/** Command deduplication over {@code idempotency_record}. */
public final class PostgresIdempotencyStore implements IdempotencyStore {
  private static final String FIND =
      "SELECT scope_key, operation, command_id, request_digest, resource_ref"
          + " FROM idempotency_record WHERE scope_key = ? AND operation = ? AND command_id = ?";
  private static final String REGISTER =
      "INSERT INTO idempotency_record (scope_key, operation, command_id, request_digest,"
          + " resource_ref, status) VALUES (?, ?, ?, ?, ?, 'COMPLETED')"
          + " ON CONFLICT (scope_key, operation, command_id) DO NOTHING RETURNING 1";
  private static final RowMapper<IdempotencyEntry> ENTRY =
      (rs, row) ->
          new IdempotencyEntry(
              rs.getString(1),
              rs.getString(2),
              rs.getObject(3, UUID.class),
              rs.getString(4),
              rs.getObject(5, UUID.class));

  private final JdbcTemplate jdbc;
  private final StoreGuard guard = new StoreGuard(LoggerFactory.getLogger(getClass()));

  public PostgresIdempotencyStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<IdempotencyEntry> find(String scopeKey, String operation, UUID commandId) {
    return guard.call(
        "store_find_idempotency",
        () -> jdbc.query(FIND, ENTRY, scopeKey, operation, commandId).stream().findFirst());
  }

  /** The insert waits for a concurrent holder of the same key; no row returned means it lost. */
  @Override
  public boolean register(IdempotencyEntry entry) {
    return guard.call(
        "store_register_idempotency",
        () ->
            !jdbc.queryForList(
                    REGISTER,
                    Integer.class,
                    entry.scopeKey(),
                    entry.operation(),
                    entry.commandId(),
                    entry.requestDigest(),
                    entry.resourceRef())
                .isEmpty());
  }
}
