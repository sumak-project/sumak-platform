package ec.gob.sumak.notification.adapter.out;

import ec.gob.sumak.notification.application.port.IdempotencyStore;
import ec.gob.sumak.notification.application.port.InboxStore;
import ec.gob.sumak.notification.application.port.NotificationStoreException;
import ec.gob.sumak.notification.application.port.StaleNotificationException;
import ec.gob.sumak.notification.domain.InboxNotification;
import ec.gob.sumak.notification.domain.MessageTemplate;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * PostgreSQL adapter over the service's own database. Parameterized SQL only; technical failures
 * surface as {@link NotificationStoreException} without SQL text or values (variables are never
 * part of a log or exception message).
 */
final class PostgresNotificationStore implements InboxStore, IdempotencyStore {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresNotificationStore.class);
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final TypeReference<Map<String, String>> STRING_MAP = new TypeReference<>() {};
  private static final String INBOX_COLUMNS =
      "n.id, n.recipient_ref, n.event_ref, n.template_id, n.message_type,"
          + " n.payload_redacted::text AS payload, n.read_at, n.created_at, n.updated_at,"
          + " n.row_version";

  private final JdbcTemplate jdbc;

  PostgresNotificationStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<MessageTemplate> findActiveTemplate(
      String code, String channel, String language) {
    try {
      return jdbc
          .query(
              "SELECT id, code, language, version, title, body FROM notification_template"
                  + " WHERE code = ? AND channel = ? AND language = ? AND active"
                  + " ORDER BY version DESC LIMIT 1",
              (rs, row) ->
                  new MessageTemplate(
                      rs.getObject("id", UUID.class),
                      rs.getString("code"),
                      rs.getString("language"),
                      rs.getInt("version"),
                      rs.getString("title"),
                      rs.getString("body")),
              code,
              channel,
              language)
          .stream()
          .findFirst();
    } catch (DataAccessException failure) {
      throw storeFailure("template read", failure);
    }
  }

  @Override
  public Optional<InboxNotification> findByNaturalKey(
      UUID recipientRef, UUID eventRef, String type) {
    return queryOne(
        "SELECT "
            + INBOX_COLUMNS
            + " FROM notification_inbox n WHERE n.recipient_ref = ? AND n.event_ref = ?"
            + " AND n.message_type = ?",
        recipientRef,
        eventRef,
        type);
  }

  @Override
  public Optional<InboxNotification> lockById(UUID id) {
    return queryOne(
        "SELECT " + INBOX_COLUMNS + " FROM notification_inbox n WHERE n.id = ? FOR UPDATE", id);
  }

  private Optional<InboxNotification> queryOne(String sql, Object... args) {
    try {
      return jdbc.query(sql, (rs, row) -> mapInbox(rs), args).stream().findFirst();
    } catch (DataAccessException failure) {
      throw storeFailure("inbox read", failure);
    }
  }

  private static InboxNotification mapInbox(java.sql.ResultSet rs) throws java.sql.SQLException {
    Timestamp readAt = rs.getTimestamp("read_at");
    return new InboxNotification(
        rs.getObject("id", UUID.class),
        rs.getObject("recipient_ref", UUID.class),
        rs.getObject("event_ref", UUID.class),
        rs.getObject("template_id", UUID.class),
        rs.getString("message_type"),
        readVariables(rs.getString("payload")),
        readAt == null ? null : readAt.toInstant(),
        rs.getTimestamp("created_at").toInstant(),
        rs.getTimestamp("updated_at").toInstant(),
        rs.getLong("row_version"));
  }

  @Override
  public void insert(InboxNotification notification) {
    try {
      jdbc.update(
          "INSERT INTO notification_inbox (id, recipient_ref, event_ref, template_id,"
              + " message_type, payload_redacted, created_at, updated_at, row_version)"
              + " VALUES (?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?)",
          notification.id(),
          notification.recipientRef(),
          notification.eventRef(),
          notification.templateId(),
          notification.messageType(),
          writeVariables(notification.variables()),
          Timestamp.from(notification.createdAt()),
          Timestamp.from(notification.updatedAt()),
          notification.rowVersion());
    } catch (DuplicateKeyException concurrent) {
      LOG.atWarn()
          .addKeyValue("operation", "inbox_insert")
          .addKeyValue("error_code", "CONCURRENT_INSERT")
          .log("Inbox insert lost a race on the natural key");
      throw new StaleNotificationException();
    } catch (DataAccessException failure) {
      throw storeFailure("inbox insert", failure);
    }
    LOG.atDebug().addKeyValue("operation", "inbox_insert").log("Inbox row inserted");
  }

  @Override
  public void update(InboxNotification next, long expectedRowVersion) {
    int rows;
    try {
      rows =
          jdbc.update(
              "UPDATE notification_inbox SET read_at = ?, updated_at = ?, row_version = ?"
                  + " WHERE id = ? AND row_version = ?",
              next.readAt() == null ? null : Timestamp.from(next.readAt()),
              Timestamp.from(next.updatedAt()),
              next.rowVersion(),
              next.id(),
              expectedRowVersion);
    } catch (DataAccessException failure) {
      throw storeFailure("inbox update", failure);
    }
    if (rows != 1) {
      LOG.atWarn()
          .addKeyValue("operation", "inbox_update")
          .addKeyValue("error_code", "STALE_ROW_VERSION")
          .log("Inbox update lost an optimistic race");
      throw new StaleNotificationException();
    }
  }

  @Override
  public List<Entry> list(UUID recipientRef, boolean unreadOnly, Position after, int limit) {
    var sql =
        new StringBuilder(
            "SELECT "
                + INBOX_COLUMNS
                + ", t.id AS t_id, t.code AS t_code, t.language AS t_language,"
                + " t.version AS t_version, t.title AS t_title, t.body AS t_body"
                + " FROM notification_inbox n LEFT JOIN notification_template t"
                + " ON t.id = n.template_id WHERE n.recipient_ref = ?");
    List<Object> args = new ArrayList<>();
    args.add(recipientRef);
    if (unreadOnly) {
      sql.append(" AND n.read_at IS NULL");
    }
    if (after != null) {
      sql.append(" AND (n.created_at, n.id) < (?, ?)");
      args.add(Timestamp.from(after.createdAt()));
      args.add(after.id());
    }
    sql.append(" ORDER BY n.created_at DESC, n.id DESC LIMIT ?");
    args.add(limit);
    try {
      return jdbc.query(
          sql.toString(),
          (rs, row) -> {
            UUID templateId = rs.getObject("t_id", UUID.class);
            MessageTemplate template =
                templateId == null
                    ? null
                    : new MessageTemplate(
                        templateId,
                        rs.getString("t_code"),
                        rs.getString("t_language"),
                        rs.getInt("t_version"),
                        rs.getString("t_title"),
                        rs.getString("t_body"));
            return new Entry(mapInbox(rs), template);
          },
          args.toArray());
    } catch (DataAccessException failure) {
      throw storeFailure("inbox list", failure);
    }
  }

  @Override
  public long countUnread(UUID recipientRef) {
    try {
      Long count =
          jdbc.queryForObject(
              "SELECT count(*) FROM notification_inbox WHERE recipient_ref = ?"
                  + " AND read_at IS NULL",
              Long.class,
              recipientRef);
      return count == null ? 0 : count;
    } catch (DataAccessException failure) {
      throw storeFailure("unread count", failure);
    }
  }

  @Override
  public Optional<Record> find(String scopeKey, String operation, UUID commandId) {
    try {
      return jdbc
          .query(
              "SELECT request_digest, resource_ref FROM idempotency_record"
                  + " WHERE scope_key = ? AND operation = ? AND command_id = ?",
              (rs, row) ->
                  new Record(
                      rs.getString("request_digest"), rs.getObject("resource_ref", UUID.class)),
              scopeKey,
              operation,
              commandId)
          .stream()
          .findFirst();
    } catch (DataAccessException failure) {
      throw storeFailure("idempotency read", failure);
    }
  }

  @Override
  public boolean register(
      String scopeKey, String operation, UUID commandId, String requestDigest, UUID resourceRef) {
    try {
      return jdbc.update(
              "INSERT INTO idempotency_record (scope_key, operation, command_id, request_digest,"
                  + " resource_ref, created_at) VALUES (?, ?, ?, ?, ?, ?)"
                  + " ON CONFLICT (scope_key, operation, command_id) DO NOTHING",
              scopeKey,
              operation,
              commandId,
              requestDigest,
              resourceRef,
              Timestamp.from(Instant.now()))
          == 1;
    } catch (DataAccessException failure) {
      throw storeFailure("idempotency insert", failure);
    }
  }

  private static String writeVariables(Map<String, String> variables) {
    try {
      return JSON.writeValueAsString(variables);
    } catch (JacksonException failure) {
      throw new IllegalStateException("variables cannot be serialized", failure);
    }
  }

  private static Map<String, String> readVariables(String json) {
    try {
      return JSON.readValue(json, STRING_MAP);
    } catch (JacksonException failure) {
      throw new IllegalStateException("stored variables are not a string map", failure);
    }
  }

  private static NotificationStoreException storeFailure(String what, DataAccessException failure) {
    LOG.atError()
        .addKeyValue("operation", "postgres_store")
        .addKeyValue("error_code", "STORE_FAILURE")
        .log("{} failed: {}", what, failure.getClass().getSimpleName());
    return new NotificationStoreException(what + " failed", failure);
  }
}
