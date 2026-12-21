package ec.gob.sumak.messaging;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Consumer deduplication over table {@code inbox_event} (ADR-0010, rule 3). {@link #register} joins
 * the caller's transaction, so the record and the event effect commit or roll back together. Only
 * the event id, type and payload digest are stored. Failures carry no SQL text or values.
 */
public class JdbcInbox {
  private static final Logger LOG = LoggerFactory.getLogger(JdbcInbox.class);
  private static final String INSERT =
      """
      INSERT INTO inbox_event (event_id, event_type, payload_digest, received_at)
      VALUES (?, ?, ?, now())
      ON CONFLICT (event_id) DO NOTHING
      """;
  private static final String SELECT_DIGEST =
      "SELECT payload_digest FROM inbox_event WHERE event_id = ?";

  /** What recording an event id found. */
  public enum Registration {
    /** First time: recorded now, apply the event. */
    RECORDED,
    /** Seen before with the same content: no effect. */
    DUPLICATE,
    /** Seen before with other content: do not apply, send to dead-letter review. */
    DIGEST_MISMATCH
  }

  private final JdbcTemplate jdbc;
  private final Function<DataAccessException, RuntimeException> failure;

  public JdbcInbox(JdbcTemplate jdbc, Function<DataAccessException, RuntimeException> failure) {
    this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    this.failure = Objects.requireNonNull(failure, "failure");
  }

  /**
   * Records the event id with the SHA-256 hex digest of its content, or tells how it matches the
   * recorded one. Never changes a recorded row.
   */
  public Registration register(UUID eventId, String eventType, String payloadDigest) {
    Objects.requireNonNull(payloadDigest, "payloadDigest");
    try {
      if (jdbc.update(INSERT, eventId, eventType, payloadDigest) == 1) {
        LOG.atDebug()
            .addKeyValue("operation", "inbox_register")
            .log("event recorded event_id={}", eventId);
        return Registration.RECORDED;
      }
      String recorded = jdbc.queryForObject(SELECT_DIGEST, String.class, eventId);
      if (payloadDigest.equals(recorded)) {
        LOG.atInfo()
            .addKeyValue("operation", "inbox_register")
            .log("duplicate event ignored event_id={}", eventId);
        return Registration.DUPLICATE;
      }
      LOG.atWarn()
          .addKeyValue("operation", "inbox_register")
          .addKeyValue("error_code", "EVENT_DIGEST_MISMATCH")
          .log("event id reused with other content event_id={}", eventId);
      return Registration.DIGEST_MISMATCH;
    } catch (DataAccessException error) {
      LOG.atError()
          .addKeyValue("operation", "inbox_register")
          .addKeyValue("error_code", "STORE_UNAVAILABLE")
          .log("inbox store failed: {}", error.getClass().getSimpleName());
      throw failure.apply(error);
    }
  }
}
