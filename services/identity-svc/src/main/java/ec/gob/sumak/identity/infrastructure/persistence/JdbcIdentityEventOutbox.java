package ec.gob.sumak.identity.infrastructure.persistence;

import ec.gob.sumak.identity.application.port.IdentityEventOutbox;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

public final class JdbcIdentityEventOutbox implements IdentityEventOutbox {
  private static final Logger LOG = LoggerFactory.getLogger(JdbcIdentityEventOutbox.class);
  private static final String INSERT =
      """
            INSERT INTO outbox_event (
                id, event_type, schema_version, aggregate_ref, aggregate_version, occurred_at, payload,
                aggregate_type, destination
            ) VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, 'identity_account', 'KAFKA')
            """;

  private final JdbcIdentityTransaction transactions;
  private final String environment;

  public JdbcIdentityEventOutbox(JdbcIdentityTransaction transactions) {
    this(transactions, "dev");
  }

  public JdbcIdentityEventOutbox(JdbcIdentityTransaction transactions, String environment) {
    this.transactions = Objects.requireNonNull(transactions, "transactions");
    this.environment = requireContractEnvironment(environment);
  }

  /** Contract enum of the envelope; adapters receive it already resolved by the configuration. */
  static String requireContractEnvironment(String environment) {
    if (!java.util.Set.of("dev", "qa", "prod").contains(environment)) {
      throw new IllegalArgumentException("environment must be dev, qa or prod");
    }
    return environment;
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
          7,
          toJson(
              envelope(
                  eventId,
                  eventType,
                  schemaVersion,
                  aggregateRef,
                  aggregateVersion,
                  occurredAt,
                  payload)));
      statement.executeUpdate();
      LOG.atDebug()
          .addKeyValue("operation", "identity.outbox.append")
          .log("outbox event {} appended in the transaction", eventType);
    } catch (SQLException failure) {
      throw new IllegalStateException("failed to append identity outbox event", failure);
    }
  }

  /**
   * Wraps the fact in the envelope of the AsyncAPI package ({@code kafka.asyncapi.json}); the
   * payload fields are nested under {@code payload} and every version travels as a string.
   */
  private Map<String, Object> envelope(
      UUID eventId,
      String eventType,
      int schemaVersion,
      UUID aggregateRef,
      long aggregateVersion,
      Instant occurredAt,
      Map<String, ?> payload) {
    var message = new LinkedHashMap<String, Object>();
    message.put("eventId", eventId.toString());
    message.put("eventType", eventType);
    message.put("schemaVersion", schemaVersion);
    message.put("producer", "identity-svc");
    message.put("aggregateType", "identity");
    message.put("aggregateRef", aggregateRef.toString());
    message.put("aggregateVersion", Long.toString(aggregateVersion));
    message.put("occurredAt", occurredAt.toString());
    message.put("environment", environment);
    message.put("audience", "restricted");
    message.put("payload", new LinkedHashMap<>(Objects.requireNonNull(payload, "payload")));
    correlationId().ifPresent(id -> message.put("correlationId", id));
    return message;
  }

  /** The MDC {@code correlation_id} when it is a uuid; the contract field is optional. */
  private static java.util.Optional<String> correlationId() {
    var value = MDC.get("correlation_id");
    if (value == null) {
      return java.util.Optional.empty();
    }
    try {
      return java.util.Optional.of(UUID.fromString(value).toString());
    } catch (IllegalArgumentException notUuid) {
      LOG.atDebug()
          .addKeyValue("operation", "identity.outbox.append")
          .log("correlation id is not a uuid and is left out of the event");
      return java.util.Optional.empty();
    }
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
    if (value instanceof Map<?, ?> nested) {
      var sorted = new java.util.TreeMap<String, Object>();
      nested.forEach((key, item) -> sorted.put((String) key, item));
      return toJson(sorted);
    }
    return "\"" + escape((String) value) + "\"";
  }

  private static String escape(String value) {
    return Objects.requireNonNull(value, "payload value")
        .replace("\\", "\\\\")
        .replace("\"", "\\\"");
  }
}
