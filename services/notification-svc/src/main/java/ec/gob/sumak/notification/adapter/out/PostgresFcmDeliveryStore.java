package ec.gob.sumak.notification.adapter.out;

import ec.gob.sumak.notification.application.port.DeliveryStore.Status;
import ec.gob.sumak.notification.application.port.FcmDeliveryStore;
import ec.gob.sumak.notification.application.port.NotificationStoreException;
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
 * PostgreSQL adapter of the FCM deliveries (table {@code notification_delivery}, channel FCM, one
 * row per event and device). Parameterized SQL only; failures never carry SQL text or values.
 */
final class PostgresFcmDeliveryStore implements FcmDeliveryStore {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresFcmDeliveryStore.class);
  private static final String CHANNEL = "FCM";
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final TypeReference<Map<String, String>> STRING_MAP = new TypeReference<>() {};

  private final JdbcTemplate jdbc;

  PostgresFcmDeliveryStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public boolean insertPending(Delivery delivery) {
    try {
      return jdbc.update(
              "INSERT INTO notification_delivery (id, event_ref, recipient_ref, destination_ref,"
                  + " channel, template_code, payload_redacted, status) VALUES (?, ?, ?, ?, ?, ?,"
                  + " ?::jsonb, 'PENDING') ON CONFLICT DO NOTHING",
              delivery.id(),
              delivery.eventRef(),
              delivery.recipientRef(),
              delivery.destinationRef(),
              CHANNEL,
              delivery.templateCode(),
              writeVariables(delivery.variables()))
          == 1;
    } catch (DataAccessException failure) {
      throw storeFailure("fcm delivery insert", failure);
    }
  }

  @Override
  public Optional<Delivery> claim(UUID deliveryId) {
    try {
      return jdbc
          .query(
              "UPDATE notification_delivery SET status = 'UNKNOWN',"
                  + " terminal_reason_code = 'IN_FLIGHT', attempts = attempts + 1,"
                  + " updated_at = now() WHERE id = ? AND channel = ? AND status = 'PENDING'"
                  + " RETURNING id, event_ref, recipient_ref, destination_ref, template_code,"
                  + " payload_redacted::text AS payload, attempts",
              (rs, row) ->
                  new Delivery(
                      rs.getObject("id", UUID.class),
                      rs.getObject("event_ref", UUID.class),
                      rs.getObject("recipient_ref", UUID.class),
                      rs.getObject("destination_ref", UUID.class),
                      rs.getString("template_code"),
                      readVariables(rs.getString("payload")),
                      rs.getInt("attempts")),
              deliveryId,
              CHANNEL)
          .stream()
          .findFirst();
    } catch (DataAccessException failure) {
      throw storeFailure("fcm delivery claim", failure);
    }
  }

  @Override
  public void finish(UUID deliveryId, Status status, String reasonCode) {
    try {
      jdbc.update(
          "UPDATE notification_delivery SET status = ?, terminal_reason_code = ?,"
              + " updated_at = now() WHERE id = ? AND channel = ?",
          status.name(),
          reasonCode,
          deliveryId,
          CHANNEL);
    } catch (DataAccessException failure) {
      throw storeFailure("fcm delivery finish", failure);
    }
  }

  @Override
  public List<UUID> stalePending(Instant before, int limit) {
    try {
      return jdbc.queryForList(
          "SELECT id FROM notification_delivery WHERE channel = ? AND status = 'PENDING'"
              + " AND updated_at < ? ORDER BY updated_at LIMIT ?",
          UUID.class,
          CHANNEL,
          Timestamp.from(before),
          limit);
    } catch (DataAccessException failure) {
      throw storeFailure("fcm delivery sweep", failure);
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
        .addKeyValue("operation", "postgres_fcm_delivery_store")
        .addKeyValue("error_code", "STORE_FAILURE")
        .log("{} failed: {}", what, failure.getClass().getSimpleName());
    return new NotificationStoreException(what + " failed", failure);
  }
}
