package ec.gob.sumak.notification.adapter.out;

import ec.gob.sumak.notification.application.port.DeliveryCanceller;
import ec.gob.sumak.notification.application.port.DeliveryStore;
import ec.gob.sumak.notification.application.port.DestinationStore;
import ec.gob.sumak.notification.application.port.EventInbox;
import ec.gob.sumak.notification.application.port.LinkTokenStore;
import ec.gob.sumak.notification.application.port.NotificationStoreException;
import ec.gob.sumak.notification.application.port.RecipientDirectory;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * PostgreSQL adapter of the event slice: consumer inbox, Telegram destinations, delivery state
 * machine and the broadcast recipient directory. Parameterized SQL only; failures surface as {@link
 * NotificationStoreException} without SQL text or values.
 */
final class PostgresEventStore
    implements EventInbox,
        DestinationStore,
        DeliveryStore,
        DeliveryCanceller,
        RecipientDirectory,
        LinkTokenStore {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresEventStore.class);
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final TypeReference<Map<String, String>> STRING_MAP = new TypeReference<>() {};
  private static final String CHANNEL = "TELEGRAM";

  private final JdbcTemplate jdbc;

  PostgresEventStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Registration register(UUID eventId, String eventType, String payloadDigest) {
    try {
      int inserted =
          jdbc.update(
              "INSERT INTO inbox_event (event_id, event_type, received_at, payload_digest)"
                  + " VALUES (?, ?, now(), ?) ON CONFLICT (event_id) DO NOTHING",
              eventId,
              eventType,
              payloadDigest);
      if (inserted == 1) {
        return Registration.RECORDED;
      }
      var stored =
          jdbc.queryForList(
              "SELECT payload_digest FROM inbox_event WHERE event_id = ?", String.class, eventId);
      // A row recorded before digests existed has none: it can only be a duplicate.
      String recorded = stored.isEmpty() ? null : stored.get(0);
      return recorded == null || recorded.equals(payloadDigest)
          ? Registration.DUPLICATE
          : Registration.DIGEST_MISMATCH;
    } catch (DataAccessException failure) {
      throw storeFailure("inbox event insert", failure);
    }
  }

  @Override
  public int cancelPending(UUID recipientRef) {
    try {
      return jdbc.update(
          "UPDATE notification_delivery SET status = 'CANCELLED',"
              + " terminal_reason_code = 'ACCOUNT_SUSPENDED', updated_at = now()"
              + " WHERE recipient_ref = ? AND channel IN ('TELEGRAM', 'FCM')"
              + " AND status = 'PENDING'",
          recipientRef);
    } catch (DataAccessException failure) {
      throw storeFailure("delivery cancel", failure);
    }
  }

  @Override
  public Optional<String> activeChatId(UUID recipientRef) {
    try {
      return jdbc
          .queryForList(
              "SELECT chat_id FROM notification_destination"
                  + " WHERE recipient_ref = ? AND channel = ? AND active",
              String.class,
              recipientRef,
              CHANNEL)
          .stream()
          .findFirst();
    } catch (DataAccessException failure) {
      throw storeFailure("destination read", failure);
    }
  }

  @Override
  public boolean hasActive(UUID recipientRef) {
    try {
      Integer count =
          jdbc.queryForObject(
              "SELECT count(*) FROM notification_destination"
                  + " WHERE recipient_ref = ? AND channel = ? AND active",
              Integer.class,
              recipientRef,
              CHANNEL);
      return count != null && count > 0;
    } catch (DataAccessException failure) {
      throw storeFailure("destination check", failure);
    }
  }

  @Override
  public UpsertResult upsert(UUID id, UUID recipientRef, String phoneHash, String chatId) {
    try {
      int rows =
          jdbc.update(
              "INSERT INTO notification_destination (id, recipient_ref, channel, phone_hash,"
                  + " chat_id, active) VALUES (?, ?, ?, ?, ?, TRUE)"
                  + " ON CONFLICT (recipient_ref, channel) WHERE channel = 'TELEGRAM' DO UPDATE SET"
                  + " phone_hash = EXCLUDED.phone_hash, chat_id = EXCLUDED.chat_id, active = TRUE,"
                  + " updated_at = now(), row_version = notification_destination.row_version + 1"
                  + " WHERE notification_destination.phone_hash IS DISTINCT FROM EXCLUDED.phone_hash"
                  + " OR notification_destination.chat_id <> EXCLUDED.chat_id"
                  + " OR NOT notification_destination.active",
              id,
              recipientRef,
              CHANNEL,
              phoneHash,
              chatId);
      return rows == 1 ? UpsertResult.LINKED : UpsertResult.UNCHANGED;
    } catch (DataAccessException failure) {
      throw storeFailure("destination upsert", failure);
    }
  }

  @Override
  public void issue(
      String tokenHash,
      UUID recipientRef,
      String displayName,
      String phoneHash,
      Instant expiresAt) {
    try {
      jdbc.update(
          "DELETE FROM telegram_link_token WHERE recipient_ref = ? AND used_at IS NULL",
          recipientRef);
      jdbc.update(
          "INSERT INTO telegram_link_token (token_hash, recipient_ref, display_name, phone_hash,"
              + " expires_at) VALUES (?, ?, ?, ?, ?)",
          tokenHash,
          recipientRef,
          displayName,
          phoneHash,
          Timestamp.from(expiresAt));
    } catch (DataAccessException failure) {
      throw storeFailure("link token insert", failure);
    }
  }

  @Override
  public Optional<Claim> claim(String tokenHash, String chatHash, Instant now) {
    try {
      var claimed =
          jdbc.query(
              "UPDATE telegram_link_token SET used_at = ?, chat_hash = ?"
                  + " WHERE token_hash = ? AND used_at IS NULL AND expires_at > ?"
                  + " RETURNING recipient_ref, display_name, phone_hash",
              (rows, index) ->
                  new Claim(
                      rows.getObject("recipient_ref", UUID.class),
                      rows.getString("display_name"),
                      rows.getString("phone_hash"),
                      false),
              Timestamp.from(now),
              chatHash,
              tokenHash,
              Timestamp.from(now));
      if (!claimed.isEmpty()) {
        return Optional.of(claimed.get(0));
      }
      return jdbc
          .query(
              "SELECT recipient_ref, display_name, phone_hash FROM telegram_link_token"
                  + " WHERE token_hash = ? AND chat_hash = ?",
              (rows, index) ->
                  new Claim(
                      rows.getObject("recipient_ref", UUID.class),
                      rows.getString("display_name"),
                      rows.getString("phone_hash"),
                      true),
              tokenHash,
              chatHash)
          .stream()
          .findFirst();
    } catch (DataAccessException failure) {
      throw storeFailure("link token claim", failure);
    }
  }

  @Override
  public boolean hasPending(UUID recipientRef, Instant now) {
    try {
      Integer count =
          jdbc.queryForObject(
              "SELECT count(*) FROM telegram_link_token"
                  + " WHERE recipient_ref = ? AND used_at IS NULL AND expires_at > ?",
              Integer.class,
              recipientRef,
              Timestamp.from(now));
      return count != null && count > 0;
    } catch (DataAccessException failure) {
      throw storeFailure("link token pending lookup", failure);
    }
  }

  @Override
  public int purgeBefore(Instant cutoff) {
    try {
      return jdbc.update(
          "DELETE FROM telegram_link_token WHERE expires_at < ? OR used_at < ?",
          Timestamp.from(cutoff),
          Timestamp.from(cutoff));
    } catch (DataAccessException failure) {
      throw storeFailure("link token purge", failure);
    }
  }

  @Override
  public boolean deactivate(UUID recipientRef) {
    try {
      return jdbc.update(
              "UPDATE notification_destination SET active = FALSE, updated_at = now(),"
                  + " row_version = row_version + 1"
                  + " WHERE recipient_ref = ? AND channel = ? AND active",
              recipientRef,
              CHANNEL)
          == 1;
    } catch (DataAccessException failure) {
      throw storeFailure("destination deactivate", failure);
    }
  }

  @Override
  public boolean insertPending(Delivery delivery) {
    try {
      return jdbc.update(
              "INSERT INTO notification_delivery (id, event_ref, recipient_ref, channel,"
                  + " template_code, payload_redacted, status) VALUES (?, ?, ?, ?, ?, ?::jsonb,"
                  + " 'PENDING') ON CONFLICT DO NOTHING",
              delivery.id(),
              delivery.eventRef(),
              delivery.recipientRef(),
              CHANNEL,
              delivery.templateCode(),
              writeVariables(delivery.variables()))
          == 1;
    } catch (DataAccessException failure) {
      throw storeFailure("delivery insert", failure);
    }
  }

  @Override
  public Optional<Delivery> claim(UUID deliveryId) {
    try {
      return jdbc
          .query(
              "UPDATE notification_delivery SET status = 'UNKNOWN',"
                  + " terminal_reason_code = 'IN_FLIGHT', attempts = attempts + 1,"
                  + " updated_at = now() WHERE id = ? AND status = 'PENDING'"
                  + " RETURNING id, event_ref, recipient_ref, template_code,"
                  + " payload_redacted::text AS payload, attempts",
              (rs, row) ->
                  new Delivery(
                      rs.getObject("id", UUID.class),
                      rs.getObject("event_ref", UUID.class),
                      rs.getObject("recipient_ref", UUID.class),
                      rs.getString("template_code"),
                      readVariables(rs.getString("payload")),
                      rs.getInt("attempts")),
              deliveryId)
          .stream()
          .findFirst();
    } catch (DataAccessException failure) {
      throw storeFailure("delivery claim", failure);
    }
  }

  @Override
  public void finish(UUID deliveryId, Status status, String reasonCode) {
    try {
      jdbc.update(
          "UPDATE notification_delivery SET status = ?, terminal_reason_code = ?,"
              + " updated_at = now() WHERE id = ?",
          status.name(),
          reasonCode,
          deliveryId);
    } catch (DataAccessException failure) {
      throw storeFailure("delivery finish", failure);
    }
  }

  @Override
  public List<UUID> stalePending(Instant before, int limit) {
    try {
      return jdbc.queryForList(
          "SELECT id FROM notification_delivery WHERE channel = 'TELEGRAM' AND status = 'PENDING'"
              + " AND updated_at < ?"
              + " ORDER BY updated_at LIMIT ?",
          UUID.class,
          Timestamp.from(before),
          limit);
    } catch (DataAccessException failure) {
      throw storeFailure("delivery sweep", failure);
    }
  }

  @Override
  public List<UUID> knownRecipients(int limit) {
    try {
      return jdbc.queryForList(
          "SELECT recipient_ref FROM (SELECT recipient_ref FROM notification_inbox UNION"
              + " SELECT recipient_ref FROM notification_destination) r"
              + " ORDER BY recipient_ref LIMIT ?",
          UUID.class,
          limit);
    } catch (DataAccessException failure) {
      throw storeFailure("recipient directory", failure);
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
        .addKeyValue("operation", "postgres_event_store")
        .addKeyValue("error_code", "STORE_FAILURE")
        .log("{} failed: {}", what, failure.getClass().getSimpleName());
    return new NotificationStoreException(what + " failed", failure);
  }
}
