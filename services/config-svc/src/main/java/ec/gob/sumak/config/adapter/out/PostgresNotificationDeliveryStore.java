package ec.gob.sumak.config.adapter.out;

import ec.gob.sumak.config.application.port.ConfigRuleNotification;
import ec.gob.sumak.config.application.port.NotificationDeliveryStore;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads committed events from config-svc's own outbox and keeps one delivery record per event in
 * {@code idempotency_record}. The Kafka state of the outbox row is neither used nor changed.
 */
public final class PostgresNotificationDeliveryStore implements NotificationDeliveryStore {
  private static final Logger LOG =
      LoggerFactory.getLogger(PostgresNotificationDeliveryStore.class);
  private static final String SCOPE = "notify-webhook";
  private static final String DESTINATION_REF = "SPRINT1_TEST_CHAT";
  private static final String CHANNEL = "TELEGRAM";
  private static final String RULE_CODE = "AGE_THRESHOLDS";
  private static final String REASON_CODE = "[A-Z0-9_]+(?::[A-Z0-9_]+)?";
  // Longer than any delivery: a claim this old belongs to an instance that stopped.
  private static final Duration ABANDONED_AFTER = Duration.ofMinutes(6);
  private static final String EXPIRE_ABANDONED =
      """
      UPDATE idempotency_record
      SET status = 'UNKNOWN', terminal_reason_code = 'ABANDONED_IN_PROGRESS'
      WHERE scope_key = ? AND operation = ? AND status = 'IN_PROGRESS' AND created_at < ?
      """;
  private static final String NEXT =
      """
      SELECT o.event_id, o.payload::text, o.occurred_at
      FROM outbox_event o
      WHERE o.event_type = 'ConfigurationRulePublished'
        AND o.destination = 'KAFKA'
        AND o.occurred_at >= ?
        AND o.payload ->> 'ruleCode' = ?
        AND NOT EXISTS (
          SELECT 1
          FROM idempotency_record r
          WHERE r.scope_key = ? AND r.operation = ? AND r.resource_ref = o.event_id)
      ORDER BY o.occurred_at
      LIMIT 1
      """;
  private static final String CLAIM =
      """
      INSERT INTO idempotency_record (
          scope_key, operation, command_id, request_digest, resource_ref, status, created_at
      ) VALUES (?, ?, ?, ?, ?, 'IN_PROGRESS', ?)
      ON CONFLICT DO NOTHING
      """;
  private static final String RECORD =
      """
      UPDATE idempotency_record
      SET status = ?, terminal_reason_code = ?
      WHERE scope_key = ? AND operation = ? AND command_id = ?
      """;
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final DataSource dataSource;

  public PostgresNotificationDeliveryStore(DataSource dataSource) {
    this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
  }

  /** The idempotency key of the webhook contract, stable across attempts and instances. */
  static UUID deliveryId(UUID eventId) {
    var name = eventId + "|" + DESTINATION_REF + "|" + CHANNEL;
    return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
  }

  @Override
  public Optional<ConfigRuleNotification> claimNext(Instant now, Instant occurredAfter) {
    try (var connection = dataSource.getConnection()) {
      expireAbandoned(connection, now);
      // Another instance may claim the selected event first; then the next one is tried.
      while (true) {
        var candidate = next(connection, occurredAfter);
        if (candidate.isEmpty()) {
          return Optional.empty();
        }
        if (claim(connection, candidate.get(), now)) {
          LOG.atDebug()
              .addKeyValue("operation", "store_claim_notification")
              .log("notification {} claimed", candidate.get().notification().deliveryId());
          return Optional.of(candidate.get().notification());
        }
      }
    } catch (SQLException failure) {
      logStoreFailure("store_claim_notification", failure);
      throw new IllegalStateException("failed to claim a notification delivery", failure);
    }
  }

  @Override
  public void record(ConfigRuleNotification notification, State state, String terminalReasonCode) {
    if (terminalReasonCode == null || !terminalReasonCode.matches(REASON_CODE)) {
      throw new IllegalArgumentException("terminal reason code must be a fixed safe code");
    }
    try (var connection = dataSource.getConnection();
        var statement = connection.prepareStatement(RECORD)) {
      statement.setString(1, state.name());
      statement.setString(2, terminalReasonCode);
      statement.setString(3, SCOPE);
      statement.setString(4, notification.destinationRef());
      statement.setObject(5, notification.deliveryId());
      statement.executeUpdate();
    } catch (SQLException failure) {
      logStoreFailure("store_record_notification", failure);
      throw new IllegalStateException("failed to record a notification delivery", failure);
    }
  }

  private static void logStoreFailure(String operation, SQLException failure) {
    LOG.atError()
        .addKeyValue("operation", operation)
        .addKeyValue("error_code", "STORE_UNAVAILABLE")
        .log("notification store failed: SQLState {}", failure.getSQLState());
  }

  private static void expireAbandoned(Connection connection, Instant now) throws SQLException {
    try (var statement = connection.prepareStatement(EXPIRE_ABANDONED)) {
      statement.setString(1, SCOPE);
      statement.setString(2, DESTINATION_REF);
      statement.setObject(3, timestamp(now.minus(ABANDONED_AFTER)));
      statement.executeUpdate();
    }
  }

  private static Optional<Candidate> next(Connection connection, Instant occurredAfter)
      throws SQLException {
    try (var statement = connection.prepareStatement(NEXT)) {
      statement.setObject(1, timestamp(occurredAfter));
      statement.setString(2, RULE_CODE);
      statement.setString(3, SCOPE);
      statement.setString(4, DESTINATION_REF);
      try (var result = statement.executeQuery()) {
        if (!result.next()) {
          return Optional.empty();
        }
        var eventId = result.getObject("event_id", UUID.class);
        var payload = result.getString("payload");
        var fields = JSON.readTree(payload);
        var notification =
            new ConfigRuleNotification(
                eventId,
                deliveryId(eventId),
                DESTINATION_REF,
                fields.required("ruleCode").asString(),
                fields.required("version").asLong(),
                Instant.parse(fields.required("effectiveFrom").asString()),
                result.getObject("occurred_at", OffsetDateTime.class).toInstant());
        return Optional.of(new Candidate(notification, sha256(payload)));
      }
    }
  }

  private static boolean claim(Connection connection, Candidate candidate, Instant now)
      throws SQLException {
    var notification = candidate.notification();
    try (var statement = connection.prepareStatement(CLAIM)) {
      statement.setString(1, SCOPE);
      statement.setString(2, notification.destinationRef());
      statement.setObject(3, notification.deliveryId());
      statement.setString(4, candidate.payloadDigest());
      statement.setObject(5, notification.eventId());
      statement.setObject(6, timestamp(now));
      return statement.executeUpdate() == 1;
    }
  }

  private static String sha256(String value) {
    try {
      var digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException unavailable) {
      throw new IllegalStateException("SHA-256 is unavailable", unavailable);
    }
  }

  private static OffsetDateTime timestamp(Instant instant) {
    return instant.atOffset(ZoneOffset.UTC);
  }

  private record Candidate(ConfigRuleNotification notification, String payloadDigest) {}
}
