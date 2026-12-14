package ec.gob.sumak.citizen.adapter.out.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.citizen.adapter.CitizenTelemetry;
import ec.gob.sumak.citizen.adapter.TestTelemetry;
import ec.gob.sumak.citizen.adapter.out.CitizenDatabase;
import ec.gob.sumak.citizen.adapter.out.CitizenTestWiring;
import ec.gob.sumak.citizen.application.OutboxRelayService;
import ec.gob.sumak.citizen.application.ProfileEventRecorder;
import ec.gob.sumak.citizen.domain.ProfileStatus;
import java.io.IOException;
import java.net.ServerSocket;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;

/**
 * Real PostgreSQL and Kafka: the relay publishes to the contract topic keyed by the aggregate
 * reference, marks PUBLISHED only after the broker acknowledged and keeps the same event pending
 * (same id) while the broker is unreachable. Synthetic data only.
 */
@Timeout(240)
class OutboxRelayKafkaIT {
  private static final String TOPIC = "dev.sumak.citizen_profile.restricted.v1";
  private static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");
  private static PostgreSQLContainer<?> postgres;
  private static KafkaContainer kafka;
  private static DataSource dataSource;
  private static JdbcTemplate jdbc;

  @BeforeAll
  static void start() throws Exception {
    postgres = new PostgreSQLContainer<>("postgres:16.16-alpine");
    postgres.start();
    CitizenDatabase.bootstrapRoles(postgres);
    CitizenDatabase.migrate(postgres);
    dataSource = CitizenDatabase.runtimeDataSource(postgres);
    jdbc = new JdbcTemplate(dataSource);
    kafka = new KafkaContainer("apache/kafka:4.1.1");
    kafka.start();
    try (var admin =
        Admin.create(
            Map.<String, Object>of(
                AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers()))) {
      admin.createTopics(List.of(new NewTopic(TOPIC, 3, (short) 1))).all().get();
    }
  }

  @AfterAll
  static void stop() {
    kafka.stop();
    postgres.stop();
  }

  @BeforeEach
  void empty() {
    jdbc.update("DELETE FROM outbox_event");
  }

  private static ProfileEventRecorder recorder() {
    return CitizenTestWiring.profileEventRecorder(dataSource, "dev");
  }

  private static OutboxRelayService relay(KafkaEventPublisher publisher, Instant now) {
    return new OutboxRelayService(
        CitizenTestWiring.outboxStore(dataSource),
        publisher,
        Clock.fixed(now, ZoneOffset.UTC),
        10,
        Duration.ofMinutes(2));
  }

  private static String stored(String column) {
    return jdbc.queryForObject("SELECT " + column + " FROM outbox_event", String.class);
  }

  @Test
  void relayPublishesInVersionOrderKeyedByAggregateRefWithTraceparentHeaderOnly() {
    var citizen = UUID.randomUUID();
    recorder().completed(citizen, ProfileStatus.ACTIVE, 1);
    recorder().updated(citizen, List.of("status"), 2);

    try (var telemetry = new TestTelemetry();
        var publisher =
            new KafkaEventPublisher(kafka.getBootstrapServers(), telemetry.telemetry, "dev")) {
      var relay = relay(publisher, NOW);
      assertThat(relay.relayBatch()).isEqualTo(1);
      assertThat(relay.relayBatch()).isEqualTo(1);
      assertThat(relay.relayBatch()).isZero();
      assertThat(telemetry.exporter.getFinishedSpanItems()).hasSize(2);
    }

    var records = consume(citizen, 2);
    assertThat(records).extracting(ConsumerRecord::key).containsOnly(citizen.toString());
    assertThat(records.get(0).value()).contains("\"eventType\": \"CitizenProfileCompleted\"");
    assertThat(records.get(1).value()).contains("\"eventType\": \"CitizenProfileUpdated\"");
    assertThat(records.get(0).headers().lastHeader("traceparent")).isNotNull();
    assertThat(records.get(0).value()).doesNotContain("traceparent").doesNotContain("trace_id");
    assertThat(
            jdbc.queryForList(
                "SELECT state FROM outbox_event ORDER BY aggregate_version", String.class))
        .containsExactly("PUBLISHED", "PUBLISHED");
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM outbox_event WHERE published_at IS NULL", Integer.class))
        .isZero();
  }

  @Test
  void unreachableBrokerLeavesTheEventPendingAndLaterDeliveryKeepsItsId() throws IOException {
    var citizen = UUID.randomUUID();
    recorder().completed(citizen, ProfileStatus.ACTIVE, 1);
    var eventId = stored("event_id::text");

    try (var unreachable =
        new KafkaEventPublisher("127.0.0.1:" + closedPort(), CitizenTelemetry.noop(), "dev")) {
      assertThat(relay(unreachable, NOW).relayBatch()).isZero();
    }

    assertThat(stored("state")).isEqualTo("PENDING");
    assertThat(stored("attempts::text")).isEqualTo("1");
    assertThat(stored("(published_at IS NULL)::text")).isEqualTo("true");
    assertThat(stored("(lease_until IS NULL)::text")).isEqualTo("true");

    try (var publisher =
        new KafkaEventPublisher(kafka.getBootstrapServers(), CitizenTelemetry.noop(), "dev")) {
      assertThat(relay(publisher, NOW.plusSeconds(1)).relayBatch()).isEqualTo(1);
    }

    assertThat(consume(citizen, 1))
        .singleElement()
        .satisfies(record -> assertThat(record.value()).contains(eventId));
    assertThat(stored("state")).isEqualTo("PUBLISHED");
    assertThat(stored("attempts::text")).isEqualTo("1");
  }

  @Test
  void topicNameFollowsTheEnvironment() {
    assertThat(KafkaEventPublisher.topicFor("qa"))
        .isEqualTo("qa.sumak.citizen_profile.restricted.v1");
    assertThat(KafkaEventPublisher.topicFor("LOCAL"))
        .isEqualTo("dev.sumak.citizen_profile.restricted.v1");
  }

  /** All records of one citizen; the topic is shared by the tests. */
  private static List<ConsumerRecord<String, String>> consume(UUID citizen, int expected) {
    Map<String, Object> config =
        Map.of(
            ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
            kafka.getBootstrapServers(),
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
                  if (citizen.toString().equals(record.key())) {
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
}
