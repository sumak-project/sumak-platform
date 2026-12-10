package ec.gob.sumak.config.persistence;

import static ec.gob.sumak.config.persistence.ConfigDatabase.query;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.config.adapter.out.KafkaEventPublisher;
import ec.gob.sumak.config.adapter.out.PostgresConfigurationParameterRepository;
import ec.gob.sumak.config.adapter.out.PostgresConfigurationPublicationStore;
import ec.gob.sumak.config.adapter.out.PostgresOutboxStore;
import ec.gob.sumak.config.application.OutboxRelayService;
import ec.gob.sumak.config.application.PublishConfigurationRuleCommand;
import ec.gob.sumak.config.application.port.EventPublicationException;
import ec.gob.sumak.config.application.port.OutboxMessage;
import ec.gob.sumak.config.domain.ConfigurationParameter;
import ec.gob.sumak.config.domain.ParameterValue;
import ec.gob.sumak.config.domain.ParameterValueType;
import java.io.IOException;
import java.net.ServerSocket;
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
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

/**
 * Integration gate: outbox events reach a real broker, on the contract topic, and survive a broker
 * that cannot be reached. Synthetic data only.
 */
@Testcontainers
@Timeout(180)
class ConfigOutboxKafkaIT {

  // Address of contracts/events/config-v1.asyncapi.yaml.
  private static final String TOPIC = "sumak.config.configuration-rule-published.v1";
  private static final Instant FROM = Instant.parse("2026-06-01T12:00:00Z");
  private static final Instant NOW = Instant.parse("2026-05-02T08:00:00Z");
  private static final UUID ACTOR = UUID.fromString("99999999-9999-9999-9999-999999999999");

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  @Container static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.1.1");

  private static PostgresConfigurationParameterRepository parameters;
  private static PostgresConfigurationPublicationStore publications;
  private static PostgresOutboxStore outbox;

  @BeforeAll
  static void prepareDatabaseAndTopic() throws Exception {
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
    try (var admin =
        Admin.create(
            Map.<String, Object>of(
                AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()))) {
      admin.createTopics(List.of(new NewTopic(TOPIC, 3, (short) 1))).all().get();
    }
  }

  @BeforeEach
  void emptyOutbox() throws SQLException {
    try (Connection c = ConfigDatabase.asRuntime(POSTGRES);
        Statement s = c.createStatement()) {
      s.execute("DELETE FROM outbox_event");
    }
  }

  @Test
  void storedEventsAreConsumedInVersionOrderWithKeyAndPayload() throws SQLException {
    var rule = register("synthetic.kafka.end-to-end");
    publish(rule, 0);
    publish(rule, 1);
    var stored = select("SELECT payload::text FROM outbox_event ORDER BY aggregate_version");

    try (var publisher = new KafkaEventPublisher(KAFKA.getBootstrapServers())) {
      var relay = relay(publisher, NOW);
      assertThat(relay.relayBatch()).isEqualTo(1);
      assertThat(relay.relayBatch()).isEqualTo(1);
      assertThat(relay.relayBatch()).isZero();
    }

    var records = consume(rule.parameterId(), 2);
    assertThat(records).extracting(ConsumerRecord::value).containsExactlyElementsOf(stored);
    assertThat(records)
        .extracting(ConsumerRecord::partition)
        .containsOnly(records.getFirst().partition());
    assertThat(
            select(
                "SELECT state || ' ' || attempts || ' ' || (published_at IS NOT NULL) "
                    + "FROM outbox_event"))
        .containsExactly("PUBLISHED 0 true", "PUBLISHED 0 true");
  }

  @Test
  void unreachableBrokerLeavesTheEventPendingAndLaterDeliveryKeepsItsId()
      throws SQLException, IOException {
    var rule = register("synthetic.kafka.outage");
    publish(rule, 0);
    var eventId = select("SELECT event_id::text FROM outbox_event").getFirst();
    var payload = select("SELECT payload::text FROM outbox_event").getFirst();

    try (var unreachable = new KafkaEventPublisher("127.0.0.1:" + closedPort())) {
      assertThat(relay(unreachable, NOW).relayBatch()).isZero();
    }

    assertThat(
            select(
                "SELECT concat_ws(' ', event_id, state, attempts, published_at IS NULL, "
                    + "lease_until IS NULL, next_attempt_at = '"
                    + NOW.plusSeconds(1)
                    + "') FROM outbox_event"))
        .containsExactly(eventId + " PENDING 1 t t t");

    try (var publisher = new KafkaEventPublisher(KAFKA.getBootstrapServers())) {
      assertThat(relay(publisher, NOW.plusSeconds(1)).relayBatch()).isEqualTo(1);
    }

    assertThat(consume(rule.parameterId(), 1))
        .singleElement()
        .satisfies(record -> assertThat(record.value()).isEqualTo(payload).contains(eventId));
    assertThat(select("SELECT concat_ws(' ', event_id, state, attempts) FROM outbox_event"))
        .containsExactly(eventId + " PUBLISHED 1");
  }

  @Test
  void unknownEventTypeIsNotSent() {
    var message = new OutboxMessage(UUID.randomUUID(), UUID.randomUUID(), "Unknown", "{}", 0, NOW);

    try (var publisher = new KafkaEventPublisher(KAFKA.getBootstrapServers())) {
      assertThatThrownBy(() -> publisher.publish(message))
          .isInstanceOf(EventPublicationException.class);
    }
  }

  private static OutboxRelayService relay(KafkaEventPublisher publisher, Instant now) {
    return new OutboxRelayService(
        outbox, publisher, Clock.fixed(now, ZoneOffset.UTC), 10, Duration.ofMinutes(2));
  }

  /** All records of one rule; the topic is shared by the tests. */
  private static List<ConsumerRecord<String, String>> consume(UUID ruleId, int expected) {
    Map<String, Object> config =
        Map.of(
            ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
            KAFKA.getBootstrapServers(),
            ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG,
            false);
    try (var consumer =
        new KafkaConsumer<>(config, new StringDeserializer(), new StringDeserializer())) {
      var partitions =
          consumer.partitionsFor(TOPIC).stream()
              .map(info -> new TopicPartition(TOPIC, info.partition()))
              .toList();
      consumer.assign(partitions);
      consumer.seekToBeginning(partitions);
      var end = consumer.endOffsets(partitions);
      var records = new ArrayList<ConsumerRecord<String, String>>();
      var deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
      while (partitions.stream().anyMatch(p -> consumer.position(p) < end.get(p))) {
        assertThat(System.nanoTime()).as("consumption timed out").isLessThan(deadline);
        consumer
            .poll(Duration.ofMillis(200))
            .forEach(
                record -> {
                  if (ruleId.toString().equals(record.key())) {
                    records.add(record);
                  }
                });
      }
      assertThat(records).hasSize(expected);
      return records;
    }
  }

  private static int closedPort() throws IOException {
    try (var socket = new ServerSocket(0)) {
      return socket.getLocalPort();
    }
  }

  private static ConfigurationParameter register(String key) {
    var parameter =
        new ConfigurationParameter(
            UUID.randomUUID(), key, "synthetic", ParameterValueType.INTEGER, true);
    parameters.register(parameter);
    return parameter;
  }

  private static void publish(ConfigurationParameter rule, long expectedVersion) {
    publications.publish(
        new PublishConfigurationRuleCommand(
            UUID.randomUUID(),
            ACTOR,
            UUID.randomUUID(),
            rule.key(),
            expectedVersion,
            new ParameterValue.IntegerValue(expectedVersion),
            FROM.plusSeconds(expectedVersion * 60)),
        NOW.minusSeconds(60 - expectedVersion));
  }

  private static List<String> select(String sql) throws SQLException {
    try (Connection c = ConfigDatabase.asRuntime(POSTGRES);
        Statement s = c.createStatement()) {
      return query(s, sql);
    }
  }
}
