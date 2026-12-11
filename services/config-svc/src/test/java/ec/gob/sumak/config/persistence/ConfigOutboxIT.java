package ec.gob.sumak.config.persistence;

import static ec.gob.sumak.config.persistence.ConfigDatabase.query;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.config.ConfigServiceApplication;
import ec.gob.sumak.config.adapter.out.PostgresConfigurationParameterRepository;
import ec.gob.sumak.config.adapter.out.PostgresConfigurationPublicationStore;
import ec.gob.sumak.config.adapter.out.PostgresOutboxStore;
import ec.gob.sumak.config.application.OutboxRelayService;
import ec.gob.sumak.config.application.PublishConfigurationRuleCommand;
import ec.gob.sumak.config.application.port.EventPublisher;
import ec.gob.sumak.config.application.port.OutboxMessage;
import ec.gob.sumak.config.application.port.StaleConfigurationVersionException;
import ec.gob.sumak.config.domain.ConfigurationParameter;
import ec.gob.sumak.config.domain.ConfigurationRuleRevision;
import ec.gob.sumak.config.domain.ParameterValue;
import ec.gob.sumak.config.domain.ParameterValueType;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Integration gate: the outbox event commits or rolls back with its publication, and leases keep
 * relays apart and rules ordered. Run as the runtime role. Synthetic data only.
 */
@Testcontainers
@Timeout(120)
class ConfigOutboxIT {

  private static final Instant FROM = Instant.parse("2026-06-01T12:00:00Z");
  private static final Instant PUBLISHED_AT = Instant.parse("2026-05-01T08:00:00.123456789Z");
  private static final Instant NOW = Instant.parse("2026-05-02T08:00:00.000001Z");
  private static final Duration LEASE = Duration.ofMinutes(2);
  private static final Duration TICK = Duration.ofNanos(1_000);
  private static final UUID ACTOR = UUID.fromString("99999999-9999-9999-9999-999999999999");

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static PostgresConfigurationParameterRepository parameters;
  private static PostgresConfigurationPublicationStore publications;
  private static PostgresOutboxStore outbox;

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
    outbox = new PostgresOutboxStore(dataSource);
  }

  /** Leasing spans all rules, so each test starts with an empty outbox. */
  @BeforeEach
  void emptyOutbox() throws SQLException {
    execute("DELETE FROM outbox_event");
  }

  @Test
  void publicationWritesOnePendingEventWithOnlyTheContractFields() throws SQLException {
    var rule = register("synthetic.event", ParameterValueType.STRING);
    var value = new ParameterValue.TextValue("synthetic-confidential-value");

    var published =
        publications.publish(command(rule.key(), 0, value, FROM.plusNanos(1_999)), PUBLISHED_AT);

    assertThat(
            select(
                "SELECT concat_ws('|', aggregate_type, aggregate_ref, aggregate_version, "
                    + "event_type, schema_version, destination, state, attempts) "
                    + "FROM outbox_event"))
        .containsExactly(
            "configuration_parameter|"
                + rule.parameterId()
                + "|1|ConfigurationRulePublished|1|KAFKA|PENDING|0");
    assertThat(
            count(
                "SELECT count(*) FROM outbox_event WHERE next_attempt_at IS NULL "
                    + "AND lease_until IS NULL AND published_at IS NULL AND occurred_at = '"
                    + published.publishedAt()
                    + "'"))
        .isEqualTo(1);
    var payload = select("SELECT payload::text FROM outbox_event").getFirst();
    var eventId = select("SELECT event_id::text FROM outbox_event").getFirst();
    assertThat(
            JsonMapper.builder()
                .build()
                .readValue(payload, new TypeReference<Map<String, Object>>() {}))
        .containsExactlyInAnyOrderEntriesOf(
            Map.<String, Object>of(
                "eventId",
                eventId,
                "occurredAt",
                published.publishedAt().toString(),
                "aggregateId",
                rule.parameterId().toString(),
                "aggregateVersion",
                1,
                "ruleId",
                rule.parameterId().toString(),
                "ruleCode",
                rule.key(),
                "version",
                1,
                "effectiveFrom",
                "2026-06-01T12:00:00.000001Z"));
    assertThat(payload)
        .doesNotContain(ACTOR.toString())
        .doesNotContain("synthetic-confidential-value");
  }

  @Test
  void eachVersionAddsOneEventUnderTheSameOrderingKey() throws SQLException {
    var rule = register("synthetic.versions");

    publish(rule, 0);
    publish(rule, 1);

    assertThat(
            select(
                "SELECT aggregate_version || ' ' || aggregate_ref || ' ' || "
                    + "(payload->>'version') FROM outbox_event ORDER BY aggregate_version"))
        .containsExactly("1 " + rule.parameterId() + " 1", "2 " + rule.parameterId() + " 2");
    assertThat(count("SELECT count(DISTINCT event_id) FROM outbox_event")).isEqualTo(2);
  }

  @Test
  void failureAfterTheOutboxAppendLeavesNoEvent() throws SQLException {
    var rule = register("synthetic.late-failure");
    var command = command(rule.key(), 0, integer(1), FROM);
    // completing the receipt is the step that follows the outbox append
    executeAsAdmin(
        "CREATE FUNCTION synthetic_failure() RETURNS trigger LANGUAGE plpgsql "
            + "AS $$ BEGIN RAISE EXCEPTION 'synthetic failure'; END $$");
    executeAsAdmin(
        "CREATE TRIGGER synthetic_failure BEFORE UPDATE ON idempotency_record "
            + "FOR EACH ROW EXECUTE FUNCTION synthetic_failure()");
    try {
      assertThatThrownBy(() -> publications.publish(command, PUBLISHED_AT))
          .isInstanceOf(IllegalStateException.class)
          .hasStackTraceContaining("synthetic failure");
    } finally {
      executeAsAdmin("DROP FUNCTION synthetic_failure() CASCADE");
    }

    assertThat(count("SELECT count(*) FROM outbox_event")).isZero();
    assertThat(receipts(command)).isZero();
    assertThat(publications.history(rule.key())).isEmpty();
  }

  @Test
  void failedOutboxInsertRollsBackTheRevisionAndTheReceipt() throws SQLException {
    var rule = register("synthetic.outbox-failure");
    var first = publish(rule, 0);
    // occupies the delivery slot of version 2, so the append violates the unique constraint
    execute(
        "INSERT INTO outbox_event (event_id, aggregate_type, aggregate_ref, aggregate_version, "
            + "event_type, schema_version, destination, payload, occurred_at) VALUES ('"
            + UUID.randomUUID()
            + "', 'configuration_parameter', '"
            + rule.parameterId()
            + "', 2, 'ConfigurationRulePublished', 1, 'KAFKA', '{}', now())");
    var before = select("SELECT to_jsonb(o)::text FROM outbox_event o ORDER BY aggregate_version");
    var command = command(rule.key(), 1, integer(2), FROM.plusSeconds(60));

    assertThatThrownBy(() -> publications.publish(command, PUBLISHED_AT.plusSeconds(1)))
        .isInstanceOf(IllegalStateException.class)
        .hasStackTraceContaining("uq_outbox_event_aggregate_delivery");

    assertThat(publications.history(rule.key())).containsExactly(first);
    assertThat(receipts(command)).isZero();
    assertThat(select("SELECT to_jsonb(o)::text FROM outbox_event o ORDER BY aggregate_version"))
        .isEqualTo(before);
  }

  @Test
  void repeatedCommandAddsNoEvent() throws SQLException {
    var rule = register("synthetic.event-replay");
    var command = command(rule.key(), 0, integer(1), FROM);
    var first = publications.publish(command, PUBLISHED_AT);
    var before = select("SELECT to_jsonb(o)::text FROM outbox_event o");

    assertThat(publications.publish(command, PUBLISHED_AT.plusSeconds(1))).isEqualTo(first);

    assertThat(before).hasSize(1);
    assertThat(select("SELECT to_jsonb(o)::text FROM outbox_event o")).isEqualTo(before);
  }

  @Test
  void staleVersionAddsNoEvent() throws SQLException {
    var rule = register("synthetic.event-stale");
    publish(rule, 0);

    for (long expected : new long[] {0, 2}) {
      var command = command(rule.key(), expected, integer(2), FROM.plusSeconds(60));
      assertThatThrownBy(() -> publications.publish(command, PUBLISHED_AT.plusSeconds(1)))
          .isInstanceOf(StaleConfigurationVersionException.class);
    }
    assertThat(count("SELECT count(*) FROM outbox_event")).isEqualTo(1);
  }

  @Test
  void ruleKeyAboveTheContractLimitIsRejectedWithoutWrites() throws SQLException {
    var rule = register("k".repeat(81));
    var command = command(rule.key(), 0, integer(1), FROM);

    assertThatThrownBy(() -> publications.publish(command, PUBLISHED_AT))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("80");

    assertThat(count("SELECT count(*) FROM outbox_event")).isZero();
    assertThat(receipts(command)).isZero();
    assertThat(publications.history(rule.key())).isEmpty();
  }

  @Test
  void ruleKeyAtTheContractLimitIsPublished() throws SQLException {
    var rule = register("l".repeat(80));

    publish(rule, 0);

    assertThat(select("SELECT payload->>'ruleCode' FROM outbox_event")).containsExactly(rule.key());
  }

  @Test
  void onlyTheLowestPendingVersionOfEachRuleIsLeased() throws SQLException {
    var first = register("synthetic.order.a");
    var second = register("synthetic.order.b");
    publish(first, 0);
    publish(first, 1);
    publish(first, 2);
    publish(second, 0);

    var leased = outbox.lease(10, NOW, NOW.plus(LEASE));

    assertThat(leased)
        .extracting(OutboxMessage::key)
        .containsExactly(first.parameterId(), second.parameterId());
    assertThat(leased).extracting(this::version).containsOnly("1");
    // later versions stay blocked while the first one is merely leased
    assertThat(outbox.lease(10, NOW, NOW.plus(LEASE))).isEmpty();

    outbox.markPublished(leased.getFirst(), NOW.plusSeconds(1));

    assertThat(
            count(
                "SELECT count(*) FROM outbox_event WHERE state = 'PUBLISHED' "
                    + "AND lease_until IS NULL AND next_attempt_at IS NULL AND published_at = '"
                    + NOW.plusSeconds(1)
                    + "'"))
        .isEqualTo(1);
    var next = outbox.lease(10, NOW.plusSeconds(1), NOW.plus(LEASE));
    assertThat(next).extracting(OutboxMessage::key).containsExactly(first.parameterId());
    assertThat(next).extracting(this::version).containsExactly("2");
  }

  @Test
  void leaseTakesTheOldestEventsUpToTheLimit() throws SQLException {
    var rules = new ArrayList<UUID>();
    for (int index = 0; index < 3; index++) {
      var rule = register("synthetic.oldest." + index);
      publications.publish(
          command(rule.key(), 0, integer(1), FROM), PUBLISHED_AT.plusSeconds(10 - index));
      rules.add(rule.parameterId());
    }

    assertThat(outbox.lease(2, NOW, NOW.plus(LEASE)))
        .extracting(OutboxMessage::key)
        .containsExactly(rules.get(2), rules.get(1));
    assertThat(outbox.lease(2, NOW, NOW.plus(LEASE)))
        .extracting(OutboxMessage::key)
        .containsExactly(rules.get(0));
  }

  @Test
  void leasedEventIsNotLeasedAgainUntilTheLeaseExpires() throws SQLException {
    publish(register("synthetic.expiry"), 0);
    var leased = outbox.lease(10, NOW, NOW.plus(LEASE)).getFirst();
    var expiry = leased.leaseUntil();

    assertThat(outbox.lease(10, expiry.minus(TICK), expiry.plus(LEASE))).isEmpty();
    var again = outbox.lease(10, expiry, expiry.plus(LEASE));

    assertThat(again)
        .containsExactly(
            new OutboxMessage(
                leased.eventId(),
                leased.key(),
                leased.eventType(),
                leased.payload(),
                0,
                expiry.plus(LEASE)));
  }

  @Test
  void rescheduleDelaysTheEventAndHoldsBackLaterVersions() throws SQLException {
    var rule = register("synthetic.reschedule");
    publish(rule, 0);
    publish(rule, 1);
    var leased = outbox.lease(10, NOW, NOW.plus(LEASE)).getFirst();
    var nextAttempt = NOW.plusSeconds(10);

    outbox.reschedule(leased, nextAttempt);

    assertThat(
            count(
                "SELECT count(*) FROM outbox_event WHERE aggregate_version = 1 "
                    + "AND state = 'PENDING' AND attempts = 1 AND lease_until IS NULL "
                    + "AND published_at IS NULL AND next_attempt_at = '"
                    + nextAttempt
                    + "'"))
        .isEqualTo(1);
    assertThat(outbox.lease(10, nextAttempt.minus(TICK), nextAttempt.plus(LEASE))).isEmpty();
    assertThat(outbox.lease(10, nextAttempt, nextAttempt.plus(LEASE)))
        .singleElement()
        .satisfies(
            retried -> {
              assertThat(retried.eventId()).isEqualTo(leased.eventId());
              assertThat(retried.payload()).isEqualTo(leased.payload());
              assertThat(retried.attempts()).isEqualTo(1);
            });
  }

  @Test
  void rescheduleUnderALostLeaseIsIgnored() throws SQLException {
    publish(register("synthetic.fence"), 0);
    var stale = outbox.lease(10, NOW, NOW.plus(LEASE)).getFirst();
    var current = outbox.lease(10, stale.leaseUntil(), stale.leaseUntil().plus(LEASE)).getFirst();
    var before = select("SELECT to_jsonb(o)::text FROM outbox_event o");

    outbox.reschedule(stale, NOW.plusSeconds(3_600));

    assertThat(select("SELECT to_jsonb(o)::text FROM outbox_event o")).isEqualTo(before);
    outbox.reschedule(current, NOW.plusSeconds(3_600));
    assertThat(count("SELECT count(*) FROM outbox_event WHERE attempts = 1")).isEqualTo(1);
  }

  @Test
  void rescheduleAfterPublicationIsIgnored() throws SQLException {
    publish(register("synthetic.published-fence"), 0);
    var leased = outbox.lease(10, NOW, NOW.plus(LEASE)).getFirst();
    outbox.markPublished(leased, NOW);
    var before = select("SELECT to_jsonb(o)::text FROM outbox_event o");

    outbox.reschedule(leased, NOW.plusSeconds(1));

    assertThat(select("SELECT to_jsonb(o)::text FROM outbox_event o")).isEqualTo(before);
    assertThat(outbox.lease(10, NOW.plus(LEASE), NOW.plus(LEASE).plus(LEASE))).isEmpty();
  }

  @Test
  void rowLockedByAnotherTransactionIsSkippedWithoutWaiting() throws SQLException {
    var locked = register("synthetic.skip.locked");
    var free = register("synthetic.skip.free");
    publish(locked, 0);
    publish(free, 0);

    try (Connection holder = ConfigDatabase.asRuntime(POSTGRES);
        Statement s = holder.createStatement()) {
      holder.setAutoCommit(false);
      assertThat(
              query(
                  s,
                  "SELECT event_id FROM outbox_event WHERE aggregate_ref = '"
                      + locked.parameterId()
                      + "' FOR UPDATE"))
          .hasSize(1);

      assertThat(outbox.lease(10, NOW, NOW.plus(LEASE)))
          .extracting(OutboxMessage::key)
          .containsExactly(free.parameterId());
      holder.rollback();
    }
  }

  @Test
  void relayDoesNotReceiveAnEventAnotherRelayIsDelivering() throws Exception {
    publish(register("synthetic.two-relays"), 0);
    var sending = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    var secondSent = new ArrayList<OutboxMessage>();
    var executor = Executors.newSingleThreadExecutor();
    try {
      var first =
          executor.submit(
              () ->
                  relay(
                          message -> {
                            sending.countDown();
                            await(release);
                          })
                      .relayBatch());
      assertThat(sending.await(30, TimeUnit.SECONDS)).isTrue();

      assertThat(relay(secondSent::add).relayBatch()).isZero();

      release.countDown();
      assertThat(first.get(30, TimeUnit.SECONDS)).isEqualTo(1);
      assertThat(secondSent).isEmpty();
    } finally {
      release.countDown();
      executor.shutdownNow();
    }
  }

  @Test
  void concurrentLeasesNeverShareAnEvent() throws Exception {
    int rules = 40;
    int relays = 8;
    for (int index = 0; index < rules; index++) {
      publish(register("synthetic.concurrent." + index), 0);
    }
    var start = new CountDownLatch(1);
    var executor = Executors.newFixedThreadPool(relays);
    try {
      var futures = new ArrayList<Future<List<UUID>>>();
      for (int index = 0; index < relays; index++) {
        futures.add(
            executor.submit(
                () -> {
                  await(start);
                  var taken = new ArrayList<UUID>();
                  List<OutboxMessage> batch;
                  do {
                    batch = outbox.lease(3, NOW, NOW.plus(LEASE));
                    batch.forEach(message -> taken.add(message.eventId()));
                  } while (!batch.isEmpty());
                  return taken;
                }));
      }
      start.countDown();
      var all = new ArrayList<UUID>();
      for (var future : futures) {
        all.addAll(future.get(60, TimeUnit.SECONDS));
      }
      assertThat(all).hasSize(rules).doesNotHaveDuplicates();
    } finally {
      executor.shutdownNow();
    }
  }

  @Test
  void relayBeansAreAbsentByDefault() {
    try (var application =
        new SpringApplicationBuilder(ConfigServiceApplication.class)
            .run(
                "--server.port=0",
                "--CONFIG_DB_URL=" + ConfigDatabase.url(POSTGRES),
                "--CONFIG_DB_USERNAME=" + ConfigDatabase.RUNTIME_USER,
                "--CONFIG_DB_PASSWORD=" + ConfigDatabase.RUNTIME_PASSWORD)) {
      assertThat(application.getBeanNamesForType(OutboxRelayService.class)).isEmpty();
      assertThat(application.getBeanNamesForType(EventPublisher.class)).isEmpty();
    }
  }

  private static OutboxRelayService relay(EventPublisher publisher) {
    return new OutboxRelayService(outbox, publisher, Clock.fixed(NOW, ZoneOffset.UTC), 10, LEASE);
  }

  private static void await(CountDownLatch latch) {
    try {
      if (!latch.await(30, TimeUnit.SECONDS)) {
        throw new IllegalStateException("latch was not released");
      }
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(interrupted);
    }
  }

  private String version(OutboxMessage message) {
    return JsonMapper.builder().build().readTree(message.payload()).get("version").asString();
  }

  private static ConfigurationParameter register(String key) {
    return register(key, ParameterValueType.INTEGER);
  }

  private static ConfigurationParameter register(String key, ParameterValueType type) {
    var parameter = new ConfigurationParameter(UUID.randomUUID(), key, "synthetic", type, true);
    parameters.register(parameter);
    return parameter;
  }

  /** Publishes the version that follows {@code expectedVersion}. */
  private static ConfigurationRuleRevision publish(
      ConfigurationParameter rule, long expectedVersion) {
    return publications.publish(
        command(
            rule.key(),
            expectedVersion,
            integer(expectedVersion),
            FROM.plusSeconds(expectedVersion * 60)),
        PUBLISHED_AT.plusSeconds(expectedVersion));
  }

  private static ParameterValue integer(long value) {
    return new ParameterValue.IntegerValue(value);
  }

  private static PublishConfigurationRuleCommand command(
      String key, long expectedVersion, ParameterValue value, Instant effectiveFrom) {
    return new PublishConfigurationRuleCommand(
        UUID.randomUUID(), ACTOR, UUID.randomUUID(), key, expectedVersion, value, effectiveFrom);
  }

  private static long receipts(PublishConfigurationRuleCommand command) throws SQLException {
    return count(
        "SELECT count(*) FROM idempotency_record WHERE command_id = '" + command.commandId() + "'");
  }

  private static long count(String sql) throws SQLException {
    return Long.parseLong(select(sql).getFirst());
  }

  private static List<String> select(String sql) throws SQLException {
    try (Connection c = ConfigDatabase.asRuntime(POSTGRES);
        Statement s = c.createStatement()) {
      return query(s, sql);
    }
  }

  private static void execute(String sql) throws SQLException {
    try (Connection c = ConfigDatabase.asRuntime(POSTGRES);
        Statement s = c.createStatement()) {
      s.execute(sql);
    }
  }

  private static void executeAsAdmin(String sql) throws SQLException {
    try (Connection c = ConfigDatabase.asAdmin(POSTGRES);
        Statement s = c.createStatement()) {
      s.execute(sql);
    }
  }
}
