package ec.gob.sumak.config.adapter.out;

import ec.gob.sumak.config.application.PublishConfigurationRuleCommand;
import ec.gob.sumak.config.application.port.ConfigurationHistory;
import ec.gob.sumak.config.application.port.ConfigurationPublicationStore;
import ec.gob.sumak.config.application.port.ConfigurationRevisionQuery;
import ec.gob.sumak.config.application.port.IdempotencyConflictException;
import ec.gob.sumak.config.application.port.StaleConfigurationVersionException;
import ec.gob.sumak.config.application.port.UnknownConfigurationParameterException;
import ec.gob.sumak.config.domain.ConfigurationRuleRevision;
import ec.gob.sumak.config.domain.ConfigurationRuleStatus;
import ec.gob.sumak.config.domain.ParameterValue;
import ec.gob.sumak.config.domain.ParameterValueType;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * Publishes revisions in one PostgreSQL transaction: command claim, parameter row lock, closing of
 * the prior revision, insert, outbox append and receipt completion. A stored value is never
 * updated.
 */
public final class PostgresConfigurationPublicationStore
    implements ConfigurationPublicationStore, ConfigurationRevisionQuery, ConfigurationHistory {
  private static final String OPERATION = "PublishConfigurationRevision";
  private static final Logger LOG =
      LoggerFactory.getLogger(PostgresConfigurationPublicationStore.class);
  private static final String INSERT_CLAIM =
      """
      INSERT INTO idempotency_record (scope_key, operation, command_id, request_digest, status)
      VALUES (?, ?, ?, ?, 'PENDING')
      ON CONFLICT (scope_key, operation, command_id) DO NOTHING
      """;
  private static final String SELECT_CLAIM =
      """
      SELECT request_digest, status, resource_ref
      FROM idempotency_record
      WHERE scope_key = ? AND operation = ? AND command_id = ?
      """;
  private static final String COMPLETE_CLAIM =
      """
      UPDATE idempotency_record
      SET status = 'COMPLETED', resource_ref = ?
      WHERE scope_key = ? AND operation = ? AND command_id = ? AND status = 'PENDING'
      """;
  private static final String LOCK_PARAMETER =
      """
      SELECT id, value_type
      FROM configuration_parameter
      WHERE key = ?
      FOR UPDATE
      """;
  private static final String SELECT_REVISIONS =
      """
      SELECT r.id, p.key, p.value_type, r.version, r.value::text AS value_json, r.state,
             r.effective_from, r.effective_until, r.approved_by_ref, r.approved_at
      FROM configuration_revision r
      JOIN configuration_parameter p ON p.id = r.parameter_id
      """;
  // Same half-open interval as ConfigurationRuleRevision.isEffectiveAt.
  private static final String WHERE_EFFECTIVE =
      """
      WHERE r.state IN ('PUBLISHED', 'SUPERSEDED')
        AND r.effective_from <= ?
        AND (r.effective_until IS NULL OR r.effective_until > ?)
      """;
  private static final String LATEST_VERSION =
      "SELECT COALESCE(MAX(version), 0) FROM configuration_revision WHERE parameter_id = ?";
  private static final String SUPERSEDE =
      """
      UPDATE configuration_revision
      SET state = 'SUPERSEDED', effective_until = ?, updated_at = ?, row_version = row_version + 1
      WHERE id = ? AND state = 'PUBLISHED'
      """;
  private static final String INSERT_REVISION =
      """
      INSERT INTO configuration_revision (
          id, parameter_id, version, value, effective_from, state, approved_by_ref, approved_at,
          created_at, updated_at
      ) VALUES (?, ?, ?, ?::jsonb, ?, 'PUBLISHED', ?, ?, ?, ?)
      """;

  private static final String INSERT_OUTBOX =
      """
      INSERT INTO outbox_event (
          event_id, aggregate_type, aggregate_ref, aggregate_version, event_type, schema_version,
          destination, payload, occurred_at
      ) VALUES (?, 'configuration_parameter', ?, ?, 'ConfigurationRulePublished', 1, 'KAFKA',
          ?::jsonb, ?)
      """;
  // Limit of ruleCode in the ConfigurationRulePublished contract.
  private static final int MAX_RULE_CODE_LENGTH = 80;

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final DataSource dataSource;

  public PostgresConfigurationPublicationStore(DataSource dataSource) {
    this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
  }

  @Override
  public ConfigurationRuleRevision publish(
      PublishConfigurationRuleCommand command, Instant publishedAt) {
    Objects.requireNonNull(command, "command");
    Objects.requireNonNull(publishedAt, "publishedAt");
    try (var connection = dataSource.getConnection()) {
      // A writer that waited for the row lock must see the version committed meanwhile.
      connection.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
      connection.setAutoCommit(false);
      try {
        var result = publish(connection, command, publishedAt);
        connection.commit();
        LOG.atDebug()
            .addKeyValue("operation", "store_publish_revision")
            .log("revision transaction committed: version {}", result.version());
        return result;
      } catch (SQLException | RuntimeException | Error failure) {
        LOG.atDebug()
            .addKeyValue("operation", "store_publish_revision")
            .log("revision transaction rolled back: {}", failure.getClass().getSimpleName());
        try {
          connection.rollback();
        } catch (SQLException rollbackFailure) {
          failure.addSuppressed(rollbackFailure);
        }
        throw failure;
      }
    } catch (SQLException failure) {
      logStoreFailure("store_publish_revision", failure);
      throw new IllegalStateException("failed to publish configuration revision", failure);
    }
  }

  @Override
  public List<ConfigurationRuleRevision> effectiveAt(Set<String> ruleKeys, Instant asOf) {
    Objects.requireNonNull(ruleKeys, "ruleKeys");
    Objects.requireNonNull(asOf, "asOf");
    var sql = SELECT_REVISIONS + WHERE_EFFECTIVE;
    if (!ruleKeys.isEmpty()) {
      sql += " AND p.key = ANY (?)";
    }
    try (var connection = dataSource.getConnection();
        var statement = connection.prepareStatement(sql)) {
      statement.setObject(1, timestamp(asOf));
      statement.setObject(2, timestamp(asOf));
      if (!ruleKeys.isEmpty()) {
        statement.setArray(3, connection.createArrayOf("varchar", ruleKeys.toArray()));
      }
      return revisions(statement);
    } catch (SQLException failure) {
      logStoreFailure("store_read_effective", failure);
      throw new IllegalStateException("failed to read effective configuration", failure);
    }
  }

  @Override
  public Optional<ConfigurationRuleRevision> replay(PublishConfigurationRuleCommand command) {
    Objects.requireNonNull(command, "command");
    try (var connection = dataSource.getConnection()) {
      try (var statement = connection.prepareStatement(SELECT_CLAIM)) {
        setKey(statement, 1, command);
        try (var result = statement.executeQuery()) {
          if (!result.next()) {
            return Optional.empty();
          }
        }
      }
      return Optional.of(priorResult(connection, command));
    } catch (SQLException failure) {
      logStoreFailure("store_read_receipt", failure);
      throw new IllegalStateException("failed to read the command receipt", failure);
    }
  }

  @Override
  public List<ConfigurationRuleRevision> history(String ruleKey) {
    try (var connection = dataSource.getConnection();
        var statement =
            connection.prepareStatement(SELECT_REVISIONS + " WHERE p.key = ? ORDER BY r.version")) {
      statement.setString(1, Objects.requireNonNull(ruleKey, "ruleKey"));
      return revisions(statement);
    } catch (SQLException failure) {
      logStoreFailure("store_read_history", failure);
      throw new IllegalStateException("failed to read configuration history", failure);
    }
  }

  /** The database cause stays out of the log: driver messages can quote stored values. */
  private static void logStoreFailure(String operation, SQLException failure) {
    LOG.atError()
        .addKeyValue("operation", operation)
        .addKeyValue("error_code", "STORE_UNAVAILABLE")
        .log("configuration store failed: SQLState {}", failure.getSQLState());
  }

  private static List<ConfigurationRuleRevision> revisions(PreparedStatement statement)
      throws SQLException {
    try (var result = statement.executeQuery()) {
      var revisions = new ArrayList<ConfigurationRuleRevision>();
      while (result.next()) {
        revisions.add(revision(result));
      }
      return List.copyOf(revisions);
    }
  }

  private static ConfigurationRuleRevision publish(
      Connection connection, PublishConfigurationRuleCommand command, Instant publishedAt)
      throws SQLException {
    if (!claim(connection, command)) {
      return priorResult(connection, command);
    }
    if (command.ruleKey().codePointCount(0, command.ruleKey().length()) > MAX_RULE_CODE_LENGTH) {
      throw new IllegalArgumentException(
          "a published rule key must not exceed " + MAX_RULE_CODE_LENGTH + " characters");
    }

    UUID parameterId;
    ParameterValueType valueType;
    try (var statement = connection.prepareStatement(LOCK_PARAMETER)) {
      statement.setString(1, command.ruleKey());
      try (var result = statement.executeQuery()) {
        if (!result.next()) {
          throw new UnknownConfigurationParameterException(command.ruleKey());
        }
        parameterId = result.getObject("id", UUID.class);
        valueType = ParameterValueType.valueOf(result.getString("value_type"));
      }
    }
    if (command.value().type() != valueType) {
      throw new IllegalArgumentException(
          "parameter " + command.ruleKey() + " requires a " + valueType + " value");
    }

    // Read after the lock, so a competing publication is already visible.
    long actualVersion;
    try (var statement = connection.prepareStatement(LATEST_VERSION)) {
      statement.setObject(1, parameterId);
      try (var result = statement.executeQuery()) {
        result.next();
        actualVersion = result.getLong(1);
      }
    }
    if (actualVersion != command.expectedVersion()) {
      throw new StaleConfigurationVersionException(
          command.ruleKey(), command.expectedVersion(), actualVersion);
    }

    var published =
        new ConfigurationRuleRevision(
            command.revisionId(),
            command.ruleKey(),
            actualVersion + 1,
            command.value(),
            ConfigurationRuleStatus.PUBLISHED,
            command.effectiveFrom(),
            null,
            command.actorRef(),
            publishedAt);
    supersedePublished(connection, parameterId, published);
    insert(connection, parameterId, published);
    appendEvent(connection, parameterId, published);
    complete(connection, command, published.revisionId());
    return published;
  }

  private static boolean claim(Connection connection, PublishConfigurationRuleCommand command)
      throws SQLException {
    try (var statement = connection.prepareStatement(INSERT_CLAIM)) {
      setKey(statement, 1, command);
      statement.setString(4, command.requestDigest());
      return statement.executeUpdate() == 1;
    }
  }

  /** Rebuilds the result as it was first returned, even if the revision was superseded since. */
  private static ConfigurationRuleRevision priorResult(
      Connection connection, PublishConfigurationRuleCommand command) throws SQLException {
    UUID resourceRef;
    try (var statement = connection.prepareStatement(SELECT_CLAIM)) {
      setKey(statement, 1, command);
      try (var result = statement.executeQuery()) {
        if (!result.next()) {
          throw new IllegalStateException("idempotency claim disappeared");
        }
        if (!result.getString("request_digest").equals(command.requestDigest())) {
          throw new IdempotencyConflictException(
              "command key was already used with a different request digest");
        }
        resourceRef = result.getObject("resource_ref", UUID.class);
        if (!"COMPLETED".equals(result.getString("status")) || resourceRef == null) {
          throw new IdempotencyConflictException("command is already in progress");
        }
      }
    }
    try (var statement = connection.prepareStatement(SELECT_REVISIONS + " WHERE r.id = ?")) {
      statement.setObject(1, resourceRef);
      try (var result = statement.executeQuery()) {
        if (!result.next()) {
          throw new IllegalStateException("idempotency record refers to a missing revision");
        }
        var stored = revision(result);
        return new ConfigurationRuleRevision(
            stored.revisionId(),
            stored.ruleKey(),
            stored.version(),
            stored.value(),
            ConfigurationRuleStatus.PUBLISHED,
            stored.effectiveFrom(),
            null,
            stored.approvedByRef(),
            stored.publishedAt());
      }
    }
  }

  private static void supersedePublished(
      Connection connection, UUID parameterId, ConfigurationRuleRevision successor)
      throws SQLException {
    ConfigurationRuleRevision prior;
    try (var statement =
        connection.prepareStatement(
            SELECT_REVISIONS + " WHERE r.parameter_id = ? AND r.state = 'PUBLISHED'")) {
      statement.setObject(1, parameterId);
      try (var result = statement.executeQuery()) {
        if (!result.next()) {
          return;
        }
        prior = revision(result);
      }
    }
    var closed = prior.supersededAt(successor.effectiveFrom());
    try (var statement = connection.prepareStatement(SUPERSEDE)) {
      statement.setObject(1, timestamp(closed.effectiveUntil()));
      statement.setObject(2, timestamp(successor.publishedAt()));
      statement.setObject(3, closed.revisionId());
      if (statement.executeUpdate() != 1) {
        throw new IllegalStateException("published revision changed while locked");
      }
    }
  }

  private static void insert(
      Connection connection, UUID parameterId, ConfigurationRuleRevision revision)
      throws SQLException {
    try (var statement = connection.prepareStatement(INSERT_REVISION)) {
      statement.setObject(1, revision.revisionId());
      statement.setObject(2, parameterId);
      statement.setLong(3, revision.version());
      statement.setString(4, revision.value().toJson());
      statement.setObject(5, timestamp(revision.effectiveFrom()));
      statement.setObject(6, revision.approvedByRef());
      statement.setObject(7, timestamp(revision.publishedAt()));
      statement.setObject(8, timestamp(revision.publishedAt()));
      statement.setObject(9, timestamp(revision.publishedAt()));
      statement.executeUpdate();
    }
  }

  /**
   * The parameter is the rule: its id is the ordering key shared by all of its versions. The
   * payload holds only the contract fields.
   */
  private static void appendEvent(
      Connection connection, UUID ruleId, ConfigurationRuleRevision revision) throws SQLException {
    var eventId = UUID.randomUUID();
    var payload = new LinkedHashMap<String, Object>();
    payload.put("eventId", eventId.toString());
    payload.put("occurredAt", revision.publishedAt().toString());
    payload.put("aggregateId", ruleId.toString());
    payload.put("aggregateVersion", revision.version());
    payload.put("ruleId", ruleId.toString());
    payload.put("ruleCode", revision.ruleKey());
    payload.put("version", revision.version());
    payload.put("effectiveFrom", revision.effectiveFrom().toString());
    try (var statement = connection.prepareStatement(INSERT_OUTBOX)) {
      statement.setObject(1, eventId);
      statement.setObject(2, ruleId);
      statement.setLong(3, revision.version());
      statement.setString(4, JSON.writeValueAsString(payload));
      statement.setObject(5, timestamp(revision.publishedAt()));
      statement.executeUpdate();
    }
  }

  private static void complete(
      Connection connection, PublishConfigurationRuleCommand command, UUID resourceRef)
      throws SQLException {
    try (var statement = connection.prepareStatement(COMPLETE_CLAIM)) {
      statement.setObject(1, resourceRef);
      setKey(statement, 2, command);
      if (statement.executeUpdate() != 1) {
        throw new IllegalStateException("idempotency command cannot be completed");
      }
    }
  }

  private static void setKey(
      PreparedStatement statement, int first, PublishConfigurationRuleCommand command)
      throws SQLException {
    statement.setString(first, command.scopeKey());
    statement.setString(first + 1, OPERATION);
    statement.setObject(first + 2, command.commandId());
  }

  private static ConfigurationRuleRevision revision(ResultSet result) throws SQLException {
    return new ConfigurationRuleRevision(
        result.getObject("id", UUID.class),
        result.getString("key"),
        result.getLong("version"),
        value(
            ParameterValueType.valueOf(result.getString("value_type")),
            result.getString("value_json")),
        ConfigurationRuleStatus.valueOf(result.getString("state")),
        instant(result, "effective_from"),
        instant(result, "effective_until"),
        result.getObject("approved_by_ref", UUID.class),
        instant(result, "approved_at"));
  }

  private static ParameterValue value(ParameterValueType type, String json) {
    return switch (type) {
      case INTEGER -> new ParameterValue.IntegerValue(Long.parseLong(json));
      case DECIMAL -> new ParameterValue.DecimalValue(new BigDecimal(json));
      case BOOLEAN -> new ParameterValue.BooleanValue(Boolean.parseBoolean(json));
      case STRING -> new ParameterValue.TextValue(JSON.readValue(json, String.class));
      case INTEGER_SET -> {
        var values = new LinkedHashMap<String, Long>();
        JSON.readTree(json)
            .properties()
            .forEach(entry -> values.put(entry.getKey(), entry.getValue().longValue()));
        yield new ParameterValue.IntegerSetValue(values);
      }
    };
  }

  private static OffsetDateTime timestamp(Instant instant) {
    return instant.atOffset(ZoneOffset.UTC);
  }

  private static Instant instant(ResultSet result, String column) throws SQLException {
    var timestamp = result.getObject(column, OffsetDateTime.class);
    return timestamp == null ? null : timestamp.toInstant();
  }
}
