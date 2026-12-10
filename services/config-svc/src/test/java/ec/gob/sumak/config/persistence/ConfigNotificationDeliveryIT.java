package ec.gob.sumak.config.persistence;

import static ec.gob.sumak.config.persistence.ConfigDatabase.query;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.config.ConfigServiceApplication;
import ec.gob.sumak.config.adapter.out.PostgresConfigurationParameterRepository;
import ec.gob.sumak.config.adapter.out.PostgresConfigurationPublicationStore;
import ec.gob.sumak.config.adapter.out.PostgresNotificationDeliveryStore;
import ec.gob.sumak.config.application.NotificationWebhookService;
import ec.gob.sumak.config.application.PublishConfigurationRuleCommand;
import ec.gob.sumak.config.application.port.NotificationDeliveryStore.State;
import ec.gob.sumak.config.application.port.NotificationGateway.Attempt;
import ec.gob.sumak.config.application.port.NotificationGateway.Outcome;
import ec.gob.sumak.config.domain.ConfigurationParameter;
import ec.gob.sumak.config.domain.ParameterValue;
import ec.gob.sumak.config.domain.ParameterValueType;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Integration gate: only committed, recent AGE_THRESHOLDS events are claimed, once, and the sender
 * is off unless enabled. Run as the runtime role. Synthetic data only.
 */
@Testcontainers
@Timeout(120)
class ConfigNotificationDeliveryIT {

  private static final Instant FROM = Instant.parse("2026-06-01T05:00:00Z");
  private static final Duration MAX_AGE = Duration.ofMinutes(5);
  private static final UUID ACTOR = UUID.fromString("99999999-9999-9999-9999-999999999999");

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static PostgresConfigurationParameterRepository parameters;
  private static PostgresConfigurationPublicationStore publications;
  private static PostgresNotificationDeliveryStore deliveries;
  private static ConfigurationParameter ages;

  private final Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);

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
    publications = new PostgresConfigurationPublicationStore(dataSource);
    deliveries = new PostgresNotificationDeliveryStore(dataSource);
    ages = register("AGE_THRESHOLDS", ParameterValueType.STRING);
  }

  /** Earlier events and records would be claimed or block a claim. */
  @BeforeEach
  void emptyOutbox() throws SQLException {
    execute("DELETE FROM outbox_event");
    execute("DELETE FROM idempotency_record WHERE scope_key = 'notify-webhook'");
  }

  @Test
  void claimsACommittedEventOnceAndRecordsItsTerminalState() throws SQLException {
    var version = publish(ages, now);
    var eventId = UUID.fromString(select("SELECT event_id::text FROM outbox_event").getFirst());

    var claimed = deliveries.claimNext(now, now.minus(MAX_AGE)).orElseThrow();

    assertThat(claimed.eventId()).isEqualTo(eventId);
    assertThat(claimed.ruleCode()).isEqualTo("AGE_THRESHOLDS");
    assertThat(claimed.ruleVersion()).isEqualTo(version);
    assertThat(claimed.effectiveFrom()).isEqualTo(FROM.plusSeconds(version));
    assertThat(claimed.occurredAt()).isEqualTo(now);
    assertThat(deliveryRecords())
        .containsExactly(claimed.deliveryId() + "|" + eventId + "|IN_PROGRESS|null");
    assertThat(deliveries.claimNext(now, now.minus(MAX_AGE))).isEmpty();

    deliveries.record(claimed, State.SENT, "SENT");

    assertThat(deliveryRecords())
        .containsExactly(claimed.deliveryId() + "|" + eventId + "|SENT|SENT");
    // The Kafka delivery of the same event is untouched.
    assertThat(select("SELECT state || '|' || attempts FROM outbox_event"))
        .containsExactly("PENDING|0");
  }

  @Test
  void otherRulesAndOldEventsAreNeverClaimed() throws SQLException {
    publish(register("synthetic.other", ParameterValueType.STRING), now);
    publish(ages, now.minus(MAX_AGE).minusSeconds(1));

    assertThat(deliveries.claimNext(now, now.minus(MAX_AGE))).isEmpty();
    assertThat(deliveryRecords()).isEmpty();
  }

  @Test
  void anAbandonedClaimBecomesUnknownAndIsNotResent() throws SQLException {
    publish(ages, now);
    deliveries.claimNext(now, now.minus(MAX_AGE)).orElseThrow();

    var later = now.plus(Duration.ofMinutes(7));

    assertThat(deliveries.claimNext(later, now.minus(MAX_AGE))).isEmpty();
    assertThat(deliveryRecords())
        .singleElement()
        .asString()
        .endsWith("|UNKNOWN|ABANDONED_IN_PROGRESS");
  }

  @Test
  void concurrentSendersNeverClaimTheSameEvent() throws Exception {
    publish(ages, now);
    publish(ages, now.plusMillis(1));

    try (var executor = Executors.newFixedThreadPool(6)) {
      var tasks =
          java.util.Collections.nCopies(
              6,
              (java.util.concurrent.Callable<List<UUID>>)
                  () -> {
                    var claimed = new ArrayList<UUID>();
                    deliveries
                        .claimNext(now, now.minus(MAX_AGE))
                        .ifPresent(notification -> claimed.add(notification.eventId()));
                    return claimed;
                  });
      var claimed = new ArrayList<UUID>();
      for (var future : executor.invokeAll(tasks)) {
        claimed.addAll(future.get());
      }
      assertThat(claimed).hasSize(2).doesNotHaveDuplicates();
    }
  }

  @Test
  void aFailedDeliveryLeavesThePublishedRevisionInPlace() throws SQLException {
    var version = publish(ages, now);
    var service =
        new NotificationWebhookService(
            deliveries,
            (notification, sentAt) -> new Attempt(Outcome.RETRY_NOT_SENT, "HTTP_429"),
            Clock.systemUTC(),
            delay -> {},
            () -> 0.5);

    assertThat(service.deliverNext().orElseThrow().state()).isEqualTo(State.FAILED);
    assertThat(
            select(
                "SELECT state FROM configuration_revision WHERE parameter_id = '"
                    + ages.parameterId()
                    + "' AND version = "
                    + version))
        .containsExactly("PUBLISHED");
    assertThat(deliveryRecords())
        .singleElement()
        .asString()
        .endsWith("|FAILED|ATTEMPTS_EXHAUSTED:HTTP_429");
  }

  @Test
  void rejectsAnUnsafeTerminalReasonCode() throws SQLException {
    publish(ages, now);
    var claimed = deliveries.claimNext(now, now.minus(MAX_AGE)).orElseThrow();

    assertThatThrownBy(() -> deliveries.record(claimed, State.FAILED, "UNSAFE FREE FORM"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theSenderIsOffByDefaultAndFailsClosedWhenEnabledIncompletely() {
    try (var context = start(Map.of())) {
      assertThat(context.getBeanNamesForType(NotificationWebhookService.class)).isEmpty();
    }
    assertThatThrownBy(() -> start(Map.of("SUMAK_NOTIFY_WEBHOOK_ENABLED", "true")).close())
        .rootCause()
        .hasMessageContaining("requires a URL");
    try (var context =
        start(
            Map.of(
                "SUMAK_NOTIFY_WEBHOOK_ENABLED",
                "true",
                "SUMAK_NOTIFY_WEBHOOK_URL",
                "https://n8n.invalid/hooks/v1/notify-telegram",
                "SUMAK_NOTIFY_WEBHOOK_CREDENTIAL",
                "synthetic-credential",
                "SUMAK_NOTIFY_WEBHOOK_HMAC_KEY",
                "synthetic-hmac-key"))) {
      assertThat(context.getBeanNamesForType(NotificationWebhookService.class)).hasSize(1);
    }
  }

  private static org.springframework.context.ConfigurableApplicationContext start(
      Map<String, String> settings) {
    var arguments = new ArrayList<String>();
    arguments.add("--server.port=0");
    arguments.add("--CONFIG_DB_URL=" + ConfigDatabase.url(POSTGRES));
    arguments.add("--CONFIG_DB_USERNAME=" + ConfigDatabase.RUNTIME_USER);
    arguments.add("--CONFIG_DB_PASSWORD=" + ConfigDatabase.RUNTIME_PASSWORD);
    settings.forEach((name, value) -> arguments.add("--" + name + "=" + value));
    return new SpringApplicationBuilder(ConfigServiceApplication.class)
        .run(arguments.toArray(String[]::new));
  }

  private static ConfigurationParameter register(String key, ParameterValueType type) {
    var parameter =
        new ConfigurationParameter(UUID.randomUUID(), key, "synthetic parameter", type, true);
    parameters.register(parameter);
    return parameter;
  }

  /** Publishes the next revision of the parameter and returns its version. */
  private static long publish(ConfigurationParameter parameter, Instant publishedAt)
      throws SQLException {
    var current =
        Long.parseLong(
            select(
                    "SELECT coalesce(max(version), 0)::text FROM configuration_revision "
                        + "WHERE parameter_id = '"
                        + parameter.parameterId()
                        + "'")
                .getFirst());
    var next = current + 1;
    publications.publish(
        new PublishConfigurationRuleCommand(
            UUID.randomUUID(),
            ACTOR,
            UUID.randomUUID(),
            parameter.key(),
            current,
            new ParameterValue.TextValue("synthetic"),
            FROM.plusSeconds(next)),
        publishedAt);
    return next;
  }

  private static List<String> deliveryRecords() throws SQLException {
    return select(
        "SELECT command_id || '|' || resource_ref || '|' || status || '|' "
            + "|| coalesce(terminal_reason_code, 'null') FROM idempotency_record "
            + "WHERE scope_key = 'notify-webhook'");
  }

  private static List<String> select(String sql) throws SQLException {
    try (var connection = ConfigDatabase.asRuntime(POSTGRES);
        var statement = connection.createStatement()) {
      return query(statement, sql);
    }
  }

  private static void execute(String sql) throws SQLException {
    try (var connection = ConfigDatabase.asRuntime(POSTGRES);
        var statement = connection.createStatement()) {
      statement.execute(sql);
    }
  }
}
