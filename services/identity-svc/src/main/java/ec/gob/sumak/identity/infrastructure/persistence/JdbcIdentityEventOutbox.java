package ec.gob.sumak.identity.infrastructure.persistence;

import ec.gob.sumak.identity.application.port.IdentityEventOutbox;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

public final class JdbcIdentityEventOutbox implements IdentityEventOutbox {
  private static final String INSERT =
      """
            INSERT INTO outbox_event (
                id, event_type, schema_version, aggregate_ref, aggregate_version, occurred_at, payload,
                aggregate_type, destination
            ) VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, 'identity_account', 'KAFKA')
            """;

  private final JdbcIdentityTransaction transactions;

  public JdbcIdentityEventOutbox(JdbcIdentityTransaction transactions) {
    this.transactions = Objects.requireNonNull(transactions, "transactions");
  }

  @Override
  public void append(
      UUID eventId,
      String eventType,
      int schemaVersion,
      UUID aggregateRef,
      long aggregateVersion,
      Instant occurredAt,
      Map<String, ?> payload) {
    try (var statement = transactions.connection().prepareStatement(INSERT)) {
      statement.setObject(1, Objects.requireNonNull(eventId, "eventId"));
      statement.setString(2, Objects.requireNonNull(eventType, "eventType"));
      statement.setInt(3, schemaVersion);
      statement.setObject(4, Objects.requireNonNull(aggregateRef, "aggregateRef"));
      statement.setLong(5, aggregateVersion);
      statement.setTimestamp(6, Timestamp.from(Objects.requireNonNull(occurredAt, "occurredAt")));
      statement.setString(
          7, toJson(withEnvelope(payload, eventId, aggregateRef, aggregateVersion, occurredAt)));
      statement.executeUpdate();
    } catch (SQLException failure) {
      throw new IllegalStateException("failed to append identity outbox event", failure);
    }
  }

  /** Adds the envelope fields required by {@code contracts/events/identity-v1.asyncapi.yaml}. */
  private static Map<String, Object> withEnvelope(
      Map<String, ?> payload,
      UUID eventId,
      UUID aggregateRef,
      long aggregateVersion,
      Instant occurredAt) {
    var message = new HashMap<String, Object>(Objects.requireNonNull(payload, "payload"));
    message.put("eventId", eventId.toString());
    message.put("aggregateId", aggregateRef.toString());
    message.put("aggregateVersion", aggregateVersion);
    message.put("occurredAt", occurredAt.toString());
    return message;
  }

  private static String toJson(Map<String, ?> payload) {
    return payload.entrySet().stream()
        .sorted(Map.Entry.comparingByKey())
        .map(entry -> "\"" + escape(entry.getKey()) + "\":" + toJsonValue(entry.getValue()))
        .collect(Collectors.joining(",", "{", "}"));
  }

  private static String toJsonValue(Object value) {
    if (value instanceof Long || value instanceof Integer) {
      return value.toString();
    }
    return "\"" + escape((String) value) + "\"";
  }

  private static String escape(String value) {
    return Objects.requireNonNull(value, "payload value")
        .replace("\\", "\\\\")
        .replace("\"", "\\\"");
  }
}
