package ec.gob.sumak.messaging;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.slf4j.Logger;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Outbox over the service database. {@link #append} joins the caller's transaction (the
 * JdbcTemplate uses the transaction-bound connection), so the event row and the state change commit
 * together. The relay side leases Kafka rows with {@code SKIP LOCKED}, so several instances can
 * relay safely. Failures carry no SQL text or values.
 */
public class JdbcOutbox<E extends PendingEvent, M extends LeasedEvent> implements RelayStore<M> {
  private static final String INSERT =
      """
      INSERT INTO outbox_event (event_id, aggregate_type, aggregate_ref, aggregate_version,
        event_type, schema_version, destination, payload, occurred_at)
      VALUES (?, ?, ?, ?, ?, ?, 'KAFKA', ?::jsonb, ?)
      ON CONFLICT (aggregate_type, aggregate_ref, aggregate_version, event_type, destination)
      DO NOTHING
      """;
  private static final String MARK_PUBLISHED =
      """
      UPDATE outbox_event
      SET state = 'PUBLISHED', published_at = ?, lease_until = NULL, next_attempt_at = NULL
      WHERE event_id = ? AND state = 'PENDING'
      """;
  private static final String RESCHEDULE =
      """
      UPDATE outbox_event
      SET attempts = attempts + 1, next_attempt_at = ?, lease_until = NULL
      WHERE event_id = ? AND state = 'PENDING' AND lease_until = ?
      """;

  private final JdbcTemplate jdbc;
  private final Binding<M> binding;

  /**
   * What differs between services.
   *
   * @param leaseSql parameters are now, now, limit and lease end; it returns {@code event_id},
   *     {@code keyColumn}, {@code event_type}, {@code payload}, {@code attempts} and {@code
   *     occurred_at}
   * @param failure builds the store exception of the owning service
   */
  public record Binding<M>(
      Logger log,
      String leaseSql,
      String keyColumn,
      MessageFactory<M> messages,
      Function<DataAccessException, RuntimeException> failure) {}

  /** Matches the canonical constructor of the service's message record. */
  @FunctionalInterface
  public interface MessageFactory<M> {
    M create(
        UUID eventId, UUID key, String eventType, String payload, int attempts, Instant leaseUntil);
  }

  protected JdbcOutbox(JdbcTemplate jdbc, Binding<M> binding) {
    this.jdbc = jdbc;
    this.binding = binding;
  }

  /**
   * Appends one event row.
   *
   * @return false when the same event (aggregate, version, type) was already recorded
   */
  public boolean append(E event) {
    try {
      int rows =
          jdbc.update(
              INSERT,
              event.eventId(),
              event.aggregateType(),
              event.aggregateRef(),
              event.aggregateVersion(),
              event.eventType(),
              event.schemaVersion(),
              event.envelope(),
              Timestamp.from(event.occurredAt()));
      binding
          .log()
          .atDebug()
          .addKeyValue("operation", "outbox_append")
          .log("outbox row appended={} event_id={}", rows == 1, event.eventId());
      return rows == 1;
    } catch (DataAccessException failure) {
      throw storeFailure("outbox_append", failure);
    }
  }

  @Override
  public List<M> lease(int limit, Instant now, Instant leaseUntil) {
    try {
      return jdbc
          .query(
              binding.leaseSql(),
              (rs, row) ->
                  new Leased<M>(
                      rs.getObject("occurred_at", OffsetDateTime.class),
                      binding
                          .messages()
                          .create(
                              rs.getObject("event_id", UUID.class),
                              rs.getObject(binding.keyColumn(), UUID.class),
                              rs.getString("event_type"),
                              rs.getString("payload"),
                              rs.getInt("attempts"),
                              leaseUntil)),
              timestamp(now),
              timestamp(now),
              limit,
              timestamp(leaseUntil))
          .stream()
          // RETURNING does not keep the order of the selection.
          .sorted((left, right) -> left.occurredAt().compareTo(right.occurredAt()))
          .map(Leased::message)
          .toList();
    } catch (DataAccessException failure) {
      throw storeFailure("store_lease_outbox", failure);
    }
  }

  @Override
  public void markPublished(M message, Instant publishedAt) {
    try {
      jdbc.update(MARK_PUBLISHED, timestamp(publishedAt), message.eventId());
    } catch (DataAccessException failure) {
      throw storeFailure("store_mark_published", failure);
    }
  }

  @Override
  public void reschedule(M message, Instant nextAttemptAt) {
    try {
      jdbc.update(
          RESCHEDULE, timestamp(nextAttemptAt), message.eventId(), timestamp(message.leaseUntil()));
    } catch (DataAccessException failure) {
      throw storeFailure("store_reschedule_outbox", failure);
    }
  }

  private RuntimeException storeFailure(String operation, DataAccessException failure) {
    binding
        .log()
        .atError()
        .addKeyValue("operation", operation)
        .addKeyValue("error_code", "STORE_UNAVAILABLE")
        .log("outbox store failed: {}", failure.getClass().getSimpleName());
    return binding.failure().apply(failure);
  }

  private static OffsetDateTime timestamp(Instant instant) {
    return instant.atOffset(ZoneOffset.UTC);
  }

  private record Leased<M>(OffsetDateTime occurredAt, M message) {}
}
