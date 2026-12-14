package ec.gob.sumak.notification.adapter.out;

import ec.gob.sumak.notification.application.port.DeviceStore;
import ec.gob.sumak.notification.application.port.NotificationStoreException;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * PostgreSQL adapter of the FCM devices (table {@code notification_destination}, channel FCM). The
 * token lives in {@code chat_id} (plain text locally; KMS envelope encryption is a follow-up before
 * any shared environment, as for Telegram). Parameterized SQL only; failures never carry SQL text,
 * values or tokens.
 */
final class PostgresDeviceStore implements DeviceStore {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresDeviceStore.class);
  private static final String CHANNEL = "FCM";

  private final JdbcTemplate jdbc;

  PostgresDeviceStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public UpsertResult upsert(
      UUID id, UUID recipientRef, String deviceKey, String platform, String token) {
    try {
      int rows =
          jdbc.update(
              "INSERT INTO notification_destination (id, recipient_ref, channel, device_key,"
                  + " platform, chat_id, active) VALUES (?, ?, ?, ?, ?, ?, TRUE)"
                  + " ON CONFLICT (recipient_ref, device_key) WHERE channel = 'FCM' DO UPDATE SET"
                  + " platform = EXCLUDED.platform, chat_id = EXCLUDED.chat_id, active = TRUE,"
                  + " updated_at = now(), row_version = notification_destination.row_version + 1"
                  + " WHERE notification_destination.chat_id <> EXCLUDED.chat_id"
                  + " OR notification_destination.platform <> EXCLUDED.platform"
                  + " OR NOT notification_destination.active",
              id,
              recipientRef,
              CHANNEL,
              deviceKey,
              platform,
              token);
      return rows == 1 ? UpsertResult.REGISTERED : UpsertResult.UNCHANGED;
    } catch (DataAccessException failure) {
      throw storeFailure("device upsert", failure);
    }
  }

  @Override
  public boolean revoke(UUID recipientRef, String deviceKey) {
    try {
      return jdbc.update(
              "UPDATE notification_destination SET active = FALSE, updated_at = now(),"
                  + " row_version = row_version + 1"
                  + " WHERE recipient_ref = ? AND channel = ? AND device_key = ? AND active",
              recipientRef,
              CHANNEL,
              deviceKey)
          > 0;
    } catch (DataAccessException failure) {
      throw storeFailure("device revoke", failure);
    }
  }

  @Override
  public int revokeAll(UUID recipientRef) {
    try {
      return jdbc.update(
          "UPDATE notification_destination SET active = FALSE, updated_at = now(),"
              + " row_version = row_version + 1"
              + " WHERE recipient_ref = ? AND channel = ? AND active",
          recipientRef,
          CHANNEL);
    } catch (DataAccessException failure) {
      throw storeFailure("device revoke all", failure);
    }
  }

  @Override
  public void disable(UUID deviceId) {
    try {
      jdbc.update(
          "UPDATE notification_destination SET active = FALSE, updated_at = now(),"
              + " row_version = row_version + 1 WHERE id = ? AND channel = ? AND active",
          deviceId,
          CHANNEL);
    } catch (DataAccessException failure) {
      throw storeFailure("device disable", failure);
    }
  }

  @Override
  public List<Device> activeDevices(UUID recipientRef) {
    try {
      return jdbc.query(
          "SELECT id, chat_id FROM notification_destination"
              + " WHERE recipient_ref = ? AND channel = ? AND active ORDER BY created_at, id",
          (rs, row) -> new Device(rs.getObject("id", UUID.class), rs.getString("chat_id")),
          recipientRef,
          CHANNEL);
    } catch (DataAccessException failure) {
      throw storeFailure("device read", failure);
    }
  }

  @Override
  public List<UUID> activeDeviceIds(UUID recipientRef) {
    try {
      return jdbc.queryForList(
          "SELECT id FROM notification_destination"
              + " WHERE recipient_ref = ? AND channel = ? AND active ORDER BY created_at, id",
          UUID.class,
          recipientRef,
          CHANNEL);
    } catch (DataAccessException failure) {
      throw storeFailure("device ids read", failure);
    }
  }

  @Override
  public java.util.Optional<String> activeToken(UUID deviceId) {
    try {
      return jdbc
          .queryForList(
              "SELECT chat_id FROM notification_destination"
                  + " WHERE id = ? AND channel = ? AND active",
              String.class,
              deviceId,
              CHANNEL)
          .stream()
          .findFirst();
    } catch (DataAccessException failure) {
      throw storeFailure("device token read", failure);
    }
  }

  private static NotificationStoreException storeFailure(String what, DataAccessException failure) {
    LOG.atError()
        .addKeyValue("operation", "postgres_device_store")
        .addKeyValue("error_code", "STORE_FAILURE")
        .log("{} failed: {}", what, failure.getClass().getSimpleName());
    return new NotificationStoreException(what + " failed", failure);
  }
}
