package ec.gob.sumak.identity.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.application.OutboxRelayService;
import ec.gob.sumak.identity.application.port.EventPublicationException;
import ec.gob.sumak.identity.application.port.OutboxMessage;
import ec.gob.sumak.identity.infrastructure.messaging.KafkaEventPublisher;
import java.io.IOException;
import java.net.ServerSocket;
import java.sql.SQLException;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
class IdentityOutboxKafkaIT {

  // Addresses of contracts/events/identity-v1.asyncapi.yaml.
  private static final String LINKED = "sumak.identity.identity-linked.v1";
  private static final String ROLES = "sumak.identity.role-assignment-changed.v1";
  private static final String SUSPENDED = "sumak.identity.account-suspended.v1";
  private static final Instant NOW = Instant.parse("2026-05-02T08:00:00Z");

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  @Container static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.1.1");

  private static IdentityDatabase database;
  private static JdbcIdentityTransaction transactions;
  private static JdbcOutboxStore outbox;

  @BeforeAll
  static void prepareDatabaseAndTopics() throws Exception {
    database = IdentityDatabase.prepare(POSTGRES);
    transactions = new JdbcIdentityTransaction(database.runtimeDataSource());
    outbox = new JdbcOutboxStore(database.runtimeDataSource());
    try (var admin =
        Admin.create(
            Map.<String, Object>of(
                AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()))) {
      admin
          .createTopics(
              List.of(LINKED, ROLES, SUSPENDED).stream()
                  .map(topic -> new NewTopic(topic, 3, (short) 1))
                  .toList())
          .all()
          .get();
    }
  }

  @BeforeEach
  void emptyOutbox() throws SQLException {
    database.execute("DELETE FROM outbox_event");
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource({
    "IdentityLinked, " + LINKED,
    "RoleAssignmentChanged, " + ROLES,
    "AccountSuspended, " + SUSPENDED
  })
  void eachFactIsConsumedFromItsContractTopicKeyedByAccount(String type, String topic)
      throws SQLException {
    var account = UUID.randomUUID();
    append(account, type, 1);
    var stored = database.select("SELECT payload::text FROM outbox_event");

    try (var publisher = new KafkaEventPublisher(KAFKA.getBootstrapServers())) {
      assertThat(relay(publisher, NOW).relayBatch()).isEqualTo(1);
    }

    assertThat(consume(topic, account, 1))
        .extracting(ConsumerRecord::value)
        .containsExactlyElementsOf(stored);
  }

  @Test
  void storedEventsAreConsumedInVersionOrderWithKeyAndPayload() throws SQLException {
    var account = UUID.randomUUID();
    append(account, "RoleAssignmentChanged", 1);
    append(account, "RoleAssignmentChanged", 2);
    var stored =
        database.select("SELECT payload::text FROM outbox_event ORDER BY aggregate_version");

    try (var publisher = new KafkaEventPublisher(KAFKA.getBootstrapServers())) {
      var relay = relay(publisher, NOW);
      assertThat(relay.relayBatch()).isEqualTo(1);
      assertThat(relay.relayBatch()).isEqualTo(1);
      assertThat(relay.relayBatch()).isZero();
    }

    var records = consume(ROLES, account, 2);
    assertThat(records).extracting(ConsumerRecord::value).containsExactlyElementsOf(stored);
    assertThat(records)
        .extracting(ConsumerRecord::partition)
        .containsOnly(records.getFirst().partition());
    assertThat(
            database.select(
                "SELECT state || ' ' || attempts || ' ' || (published_at IS NOT NULL) "
                    + "FROM outbox_event"))
        .containsExactly("PUBLISHED 0 true", "PUBLISHED 0 true");
  }

  @Test
  void unreachableBrokerLeavesTheEventPendingAndLaterDeliveryKeepsItsId()
      throws SQLException, IOException {
    var account = UUID.randomUUID();
    append(account, "IdentityLinked", 1);
    var eventId = database.select("SELECT id::text FROM outbox_event").getFirst();
    var payload = database.select("SELECT payload::text FROM outbox_event").getFirst();

    try (var unreachable = new KafkaEventPublisher("127.0.0.1:" + closedPort())) {
      assertThat(relay(unreachable, NOW).relayBatch()).isZero();
    }

    assertThat(
            database.select(
                "SELECT concat_ws(' ', id, state, attempts, published_at IS NULL, "
                    + "lease_until IS NULL, next_attempt_at = '"
                    + NOW.plusSeconds(1)
                    + "') FROM outbox_event"))
        .containsExactly(eventId + " PENDING 1 t t t");

    try (var publisher = new KafkaEventPublisher(KAFKA.getBootstrapServers())) {
      assertThat(relay(publisher, NOW.plusSeconds(1)).relayBatch()).isEqualTo(1);
    }

    assertThat(consume(LINKED, account, 1))
        .singleElement()
        .satisfies(record -> assertThat(record.value()).isEqualTo(payload).contains(eventId));
    assertThat(database.select("SELECT concat_ws(' ', id, state, attempts) FROM outbox_event"))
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

  @Test
  void missingBootstrapServersAreRejected() {
    for (var servers : new String[] {null, "", " "}) {
      assertThatThrownBy(() -> new KafkaEventPublisher(servers))
          .isInstanceOf(IllegalArgumentException.class);
    }
  }

  private static OutboxRelayService relay(KafkaEventPublisher publisher, Instant now) {
    return new OutboxRelayService(
        outbox, publisher, Clock.fixed(now, ZoneOffset.UTC), 10, Duration.ofMinutes(2));
  }

  /** All records of one account on one topic; topics are shared by the tests. */
  private static List<ConsumerRecord<String, String>> consume(
      String topic, UUID accountId, int expected) {
    Map<String, Object> config =
        Map.of(
            ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
            KAFKA.getBootstrapServers(),
            ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG,
            false);
    try (var consumer =
        new KafkaConsumer<>(config, new StringDeserializer(), new StringDeserializer())) {
      var partitions =
          consumer.partitionsFor(topic).stream()
              .map(info -> new TopicPartition(topic, info.partition()))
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
                  if (accountId.toString().equals(record.key())) {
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

  private static void append(UUID account, String type, long version) {
    var events = new JdbcIdentityEventOutbox(transactions);
    transactions.required(
        () -> {
          events.append(
              UUID.randomUUID(),
              type,
              1,
              account,
              version,
              NOW.minusSeconds(60 - version),
              Map.of("accountRef", account.toString()));
          return null;
        });
  }
}
