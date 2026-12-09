package ec.gob.sumak.config.persistence;

import static ec.gob.sumak.config.persistence.ConfigDatabase.query;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.config.ConfigServiceApplication;
import ec.gob.sumak.config.adapter.out.PostgresConfigurationParameterRepository;
import ec.gob.sumak.config.adapter.out.PostgresConfigurationPublicationStore;
import ec.gob.sumak.config.application.PublishConfigurationRuleCommand;
import ec.gob.sumak.config.application.PublishConfigurationRuleService;
import ec.gob.sumak.config.application.port.ConfigurationParameterRepository;
import ec.gob.sumak.config.application.port.ConfigurationPublicationStore;
import ec.gob.sumak.config.application.port.DuplicateParameterKeyException;
import ec.gob.sumak.config.application.port.IdempotencyConflictException;
import ec.gob.sumak.config.application.port.StaleConfigurationVersionException;
import ec.gob.sumak.config.application.port.UnknownConfigurationParameterException;
import ec.gob.sumak.config.domain.ConfigurationParameter;
import ec.gob.sumak.config.domain.ConfigurationRuleStatus;
import ec.gob.sumak.config.domain.ParameterValue;
import ec.gob.sumak.config.domain.ParameterValueType;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Integration gate: the PostgreSQL adapters, run as the runtime role, keep parameters typed,
 * revisions immutable and publications atomic and idempotent. Synthetic data only.
 */
@Testcontainers
class ConfigPublicationPersistenceIT {

  private static final Instant FROM = Instant.parse("2026-06-01T12:00:00Z");
  private static final Instant PUBLISHED_AT = Instant.parse("2026-05-01T08:00:00.123456789Z");
  private static final UUID ACTOR = UUID.fromString("99999999-9999-9999-9999-999999999999");

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static PostgresConfigurationParameterRepository parameters;
  private static PostgresConfigurationPublicationStore store;

  @BeforeAll
  static void migrateAndConnectAsRuntime() throws Exception {
    ConfigDatabase.bootstrapRoles(POSTGRES);
    ConfigDatabase.migrate(POSTGRES);
    var dataSource =
        new DriverManagerDataSource(
            ConfigDatabase.url(POSTGRES),
            ConfigDatabase.RUNTIME_USER,
            ConfigDatabase.RUNTIME_PASSWORD);
    parameters = new PostgresConfigurationParameterRepository(dataSource);
    store = new PostgresConfigurationPublicationStore(dataSource);
  }

  @Test
  void defaultProfileCreatesThePersistenceBeans() {
    try (var application =
        new SpringApplicationBuilder(ConfigServiceApplication.class)
            .run(
                "--server.port=0",
                "--CONFIG_DB_URL=" + ConfigDatabase.url(POSTGRES),
                "--CONFIG_DB_USERNAME=" + ConfigDatabase.RUNTIME_USER,
                "--CONFIG_DB_PASSWORD=" + ConfigDatabase.RUNTIME_PASSWORD)) {
      assertThat(application.getBean(ConfigurationParameterRepository.class))
          .isInstanceOf(PostgresConfigurationParameterRepository.class);
      assertThat(application.getBean(ConfigurationPublicationStore.class))
          .isInstanceOf(PostgresConfigurationPublicationStore.class);
      assertThat(application.getBean(PublishConfigurationRuleService.class)).isNotNull();
    }
  }

  @Test
  void parameterKeyIsUnique() {
    var original = register("synthetic.unique", ParameterValueType.INTEGER);
    var duplicate =
        new ConfigurationParameter(
            UUID.randomUUID(), original.key(), "other", ParameterValueType.STRING, false);

    assertThatThrownBy(() -> parameters.register(duplicate))
        .isInstanceOf(DuplicateParameterKeyException.class);
    assertThat(parameters.findByKey(original.key())).contains(original);
    assertThat(parameters.findByKey("synthetic.absent")).isEmpty();
  }

  @Test
  void everyValueTypeRoundTrips() {
    List<ParameterValue> values =
        List.of(
            new ParameterValue.IntegerValue(Long.MIN_VALUE),
            new ParameterValue.IntegerValue(Long.MAX_VALUE),
            new ParameterValue.DecimalValue(new BigDecimal("-12345678901234567890.0000001200")),
            new ParameterValue.DecimalValue(new BigDecimal("1E+3")),
            new ParameterValue.DecimalValue(new BigDecimal("0.00")),
            new ParameterValue.BooleanValue(true),
            new ParameterValue.BooleanValue(false),
            new ParameterValue.TextValue(" q\"b\\s/\n\r\t\b\f\u0001\u001f señal 🗳 "),
            new ParameterValue.TextValue("true"),
            new ParameterValue.IntegerSetValue(
                Map.of("voting", 16L, "access", Long.MAX_VALUE, "Report", -1L)));

    for (int index = 0; index < values.size(); index++) {
      var value = values.get(index);
      var key = "synthetic.round-trip." + index;
      register(key, value.type());

      var published = store.publish(command(key, 0, value, FROM), PUBLISHED_AT);

      assertThat(parameters.findByKey(key).orElseThrow().valueType()).isEqualTo(value.type());
      assertThat(published.value()).isEqualTo(value);
      assertThat(store.history(key)).containsExactly(published);
    }
  }

  @Test
  void unknownParameterIsRejectedWithoutTrace() throws SQLException {
    var command = command("synthetic.unknown", 0, integer(1), FROM);

    assertThatThrownBy(() -> store.publish(command, PUBLISHED_AT))
        .isInstanceOf(UnknownConfigurationParameterException.class);
    assertThat(receipts(command)).isZero();
    assertThat(store.history("synthetic.unknown")).isEmpty();
  }

  @Test
  void typeMismatchIsRejectedWithoutTrace() throws SQLException {
    register("synthetic.mismatch", ParameterValueType.INTEGER);
    var command = command("synthetic.mismatch", 0, new ParameterValue.TextValue("1"), FROM);

    assertThatThrownBy(() -> store.publish(command, PUBLISHED_AT))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("INTEGER");
    assertThat(receipts(command)).isZero();
    assertThat(store.history("synthetic.mismatch")).isEmpty();
  }

  @Test
  void publicationSupersedesThePriorRevisionWithoutRewritingItsValue() throws SQLException {
    var key = "synthetic.supersede";
    register(key, ParameterValueType.INTEGER);
    var first = store.publish(command(key, 0, integer(1), FROM), PUBLISHED_AT);
    var secondCommand = command(key, 1, integer(2), FROM.plusSeconds(60));
    var second = store.publish(secondCommand, PUBLISHED_AT.plusSeconds(1));
    var third =
        store.publish(
            command(key, 2, integer(3), FROM.plusSeconds(120)), PUBLISHED_AT.plusSeconds(2));

    assertThat(List.of(first.version(), second.version(), third.version()))
        .containsExactly(1L, 2L, 3L);
    assertThat(first.effectiveUntil()).isNull();
    assertThat(store.history(key))
        .containsExactly(
            first.supersededAt(second.effectiveFrom()),
            second.supersededAt(third.effectiveFrom()),
            third);
    assertThat(third.status()).isEqualTo(ConfigurationRuleStatus.PUBLISHED);
    assertThat(third.approvedByRef()).isEqualTo(ACTOR);
    assertThat(receipts(secondCommand)).isEqualTo(1);
  }

  @Test
  void nonLaterStartRollsBackThePublication() throws SQLException {
    var key = "synthetic.not-later";
    register(key, ParameterValueType.INTEGER);
    store.publish(command(key, 0, integer(1), FROM), PUBLISHED_AT);
    var before = rows(key);

    for (Instant start : new Instant[] {FROM, FROM.plusNanos(999), FROM.minusSeconds(1)}) {
      var command = command(key, 1, integer(2), start);
      assertThatThrownBy(() -> store.publish(command, PUBLISHED_AT.plusSeconds(1)))
          .isInstanceOf(IllegalArgumentException.class);
      assertThat(receipts(command)).isZero();
    }
    assertThat(rows(key)).isEqualTo(before);
  }

  @Test
  void failureAfterClosingThePriorRevisionRestoresItAndLeavesNoReceipt() throws SQLException {
    var key = "synthetic.rollback";
    register(key, ParameterValueType.INTEGER);
    var first = store.publish(command(key, 0, integer(1), FROM), PUBLISHED_AT);
    var before = rows(key);
    // reusing the revision id fails on insert, after the prior revision was already closed
    var command =
        new PublishConfigurationRuleCommand(
            UUID.randomUUID(), ACTOR, first.revisionId(), key, 1, integer(2), FROM.plusSeconds(60));

    assertThatThrownBy(() -> store.publish(command, PUBLISHED_AT.plusSeconds(1)))
        .isInstanceOf(IllegalStateException.class)
        .hasCauseInstanceOf(SQLException.class);
    assertThat(receipts(command)).isZero();
    assertThat(rows(key)).isEqualTo(before);
  }

  @Test
  void repeatedCommandReturnsTheFirstResultWithoutNewRows() throws SQLException {
    var key = "synthetic.replay";
    register(key, ParameterValueType.INTEGER);
    var command = command(key, 0, integer(1), FROM.plusNanos(1_999));
    var first = store.publish(command, PUBLISHED_AT);

    assertThat(store.publish(command, PUBLISHED_AT.plusSeconds(1))).isEqualTo(first);

    store.publish(command(key, 1, integer(2), FROM.plusSeconds(60)), PUBLISHED_AT.plusSeconds(2));
    var before = rows(key);
    var receiptsBefore = count("SELECT count(*) FROM idempotency_record");
    var retry =
        new PublishConfigurationRuleCommand(
            command.commandId(),
            ACTOR,
            UUID.randomUUID(),
            key,
            0,
            integer(1),
            FROM.plusNanos(1_001));

    assertThat(store.publish(retry, PUBLISHED_AT.plusSeconds(3))).isEqualTo(first);
    assertThat(rows(key)).isEqualTo(before);
    assertThat(count("SELECT count(*) FROM idempotency_record")).isEqualTo(receiptsBefore);
    assertThat(receipts(command)).isEqualTo(1);
  }

  @Test
  void sameCommandWithADifferentDigestConflicts() throws SQLException {
    var key = "synthetic.conflict";
    register(key, ParameterValueType.INTEGER);
    var command = command(key, 0, integer(1), FROM);
    store.publish(command, PUBLISHED_AT);
    var before = rows(key);
    var changed =
        new PublishConfigurationRuleCommand(
            command.commandId(), ACTOR, command.revisionId(), key, 0, integer(2), FROM);

    assertThatThrownBy(() -> store.publish(changed, PUBLISHED_AT.plusSeconds(1)))
        .isInstanceOf(IdempotencyConflictException.class);
    assertThat(rows(key)).isEqualTo(before);
    assertThat(receipts(command)).isEqualTo(1);
  }

  @Test
  void commandIdsAreScopedByActor() throws SQLException {
    var key = "synthetic.actor-scope";
    register(key, ParameterValueType.INTEGER);
    var command = command(key, 0, integer(1), FROM);
    store.publish(command, PUBLISHED_AT);
    var otherActor =
        new PublishConfigurationRuleCommand(
            command.commandId(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            key,
            1,
            integer(2),
            FROM.plusSeconds(60));

    assertThat(store.publish(otherActor, PUBLISHED_AT.plusSeconds(1)).version()).isEqualTo(2);
    assertThat(receipts(command)).isEqualTo(2);
  }

  @Test
  void staleExpectedVersionIsRejectedWithoutTrace() throws SQLException {
    var key = "synthetic.stale";
    register(key, ParameterValueType.INTEGER);
    store.publish(command(key, 0, integer(1), FROM), PUBLISHED_AT);
    var before = rows(key);

    for (long expected : new long[] {0, 2}) {
      var command = command(key, expected, integer(2), FROM.plusSeconds(60));
      assertThatThrownBy(() -> store.publish(command, PUBLISHED_AT.plusSeconds(1)))
          .isInstanceOf(StaleConfigurationVersionException.class);
      assertThat(receipts(command)).isZero();
    }
    assertThat(rows(key)).isEqualTo(before);
  }

  private static ConfigurationParameter register(String key, ParameterValueType type) {
    var parameter = new ConfigurationParameter(UUID.randomUUID(), key, "synthetic", type, true);
    parameters.register(parameter);
    return parameter;
  }

  private static ParameterValue integer(long value) {
    return new ParameterValue.IntegerValue(value);
  }

  private static PublishConfigurationRuleCommand command(
      String key, long expectedVersion, ParameterValue value, Instant effectiveFrom) {
    return new PublishConfigurationRuleCommand(
        UUID.randomUUID(), ACTOR, UUID.randomUUID(), key, expectedVersion, value, effectiveFrom);
  }

  /** Complete stored rows, so that any change at all is detected. */
  private static List<String> rows(String key) throws SQLException {
    try (Connection c = ConfigDatabase.asRuntime(POSTGRES);
        Statement s = c.createStatement()) {
      return query(
          s,
          "SELECT to_jsonb(r)::text FROM configuration_revision r "
              + "JOIN configuration_parameter p ON p.id = r.parameter_id WHERE p.key = '"
              + key
              + "' ORDER BY r.version");
    }
  }

  private static long receipts(PublishConfigurationRuleCommand command) throws SQLException {
    return count(
        "SELECT count(*) FROM idempotency_record WHERE command_id = '" + command.commandId() + "'");
  }

  private static long count(String sql) throws SQLException {
    try (Connection c = ConfigDatabase.asRuntime(POSTGRES);
        Statement s = c.createStatement()) {
      return Long.parseLong(query(s, sql).getFirst());
    }
  }
}
