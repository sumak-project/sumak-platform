package ec.gob.sumak.voteeligibility.adapter.out;

import ec.gob.sumak.voteeligibility.application.port.IdempotencyEntry;
import ec.gob.sumak.voteeligibility.application.port.IdempotencyStore;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/** Command deduplication over {@code idempotency_record}. */
public final class PostgresIdempotencyStore implements IdempotencyStore {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresIdempotencyStore.class);

  private final JdbcTemplate jdbc;

  public PostgresIdempotencyStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<IdempotencyEntry> find(String scopeKey, String operation, UUID commandId) {
    return Statements.run(
        LOG,
        "store_find_idempotency",
        () ->
            jdbc
                .query(
                    """
                    SELECT scope_key, operation, command_id, request_digest, resource_ref
                    FROM idempotency_record
                    WHERE scope_key = ? AND operation = ? AND command_id = ?
                    """,
                    (rs, row) ->
                        new IdempotencyEntry(
                            rs.getString("scope_key"),
                            rs.getString("operation"),
                            rs.getObject("command_id", UUID.class),
                            rs.getString("request_digest"),
                            rs.getObject("resource_ref", UUID.class)),
                    scopeKey,
                    operation,
                    commandId)
                .stream()
                .findFirst());
  }

  /** The insert waits for a concurrent holder of the same key and then reports no new row. */
  @Override
  public boolean register(IdempotencyEntry entry) {
    int inserted =
        Statements.run(
            LOG,
            "store_register_idempotency",
            () ->
                jdbc.update(
                    """
                    INSERT INTO idempotency_record (scope_key, operation, command_id,
                      request_digest, resource_ref, status)
                    VALUES (?, ?, ?, ?, ?, 'COMPLETED')
                    ON CONFLICT (scope_key, operation, command_id) DO NOTHING
                    """,
                    entry.scopeKey(),
                    entry.operation(),
                    entry.commandId(),
                    entry.requestDigest(),
                    entry.resourceRef()));
    return inserted == 1;
  }
}
