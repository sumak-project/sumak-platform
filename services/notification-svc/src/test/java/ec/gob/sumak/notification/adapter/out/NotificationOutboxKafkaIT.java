package ec.gob.sumak.notification.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.notification.adapter.NotificationTelemetry;
import ec.gob.sumak.notification.adapter.TestTelemetry;
import ec.gob.sumak.notification.adapter.out.kafka.KafkaEventPublisher;
import ec.gob.sumak.notification.application.NotificationEventRecorder;
import ec.gob.sumak.notification.application.OutboxRelayService;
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
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;

/**
 * Real PostgreSQL and Kafka: the relay publishes to the configured topic keyed by the recipient
 * reference, marks PUBLISHED only after the broker acknowledged and keeps the same event pending
 * (same id) while the broker is unreachable. The topic name is test configuration, as in a real
 * deployment. Synthetic data only.
 */
@Timeout(240)
class NotificationOutboxKafkaIT {
  private static final String TOPIC = "it.sumak.notification.restricted.v1";
  private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
  private static PostgreSQLContainer<?> postgres;
  private static KafkaContainer kafka;
  private static JdbcTemplate jdbc;
  private static PostgresOutboxStore outbox;
  private static NotificationEventRecorder recorder;

  @BeforeAll
  static void start() throws SQLException, Exception {
    postgres = new PostgreSQLContainer<>("postgres:16.16-alpine");
    postgres.start();
    NotificationDatabase.bootstrapRoles(postgres);
    NotificationDatabase.migrate(postgres);
    jdbc = new JdbcTemplate(NotificationDatabase.runtimeDataSource(postgres));
    outbox = new PostgresOutboxStore(jdbc);
    recorder = new NotificationEventRecorder(outbox, Clock.systemUTC(), "dev");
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

  private static OutboxRelayService relay(KafkaEventPublisher publisher, Instant now) {
    return new OutboxRelayService(
        outbox, publisher, Clock.fixed(now, ZoneOffset.UTC), 10, Duration.ofMinutes(2));
  }

  private static String stored(String column) {
    return jdbc.queryForObject("SELECT " + column + " FROM outbox_event", String.class);
  }

  @Test
  void relayPublishesInVersionOrderKeyedByRecipientWithTraceparentHeaderOnly() {
    var recipient = UUID.fromString("00000000-0000-4000-8000-000000000d01");
    var notification = UUID.fromString("00000000-0000-4000-8000-000000000d02");
    recorder.created(notification, recipient, "IDENTITY_LINKED", 1);
    recorder.read(notification, recipient, NOW, 2);

    try (var telemetry = new TestTelemetry();
        var publisher =
            new KafkaEventPublisher(kafka.getBootstrapServers(), telemetry.telemetry, TOPIC)) {
      var relay = relay(publisher, NOW);
      assertThat(relay.relayBatch()).isEqualTo(1);
      assertThat(relay.relayBatch()).isEqualTo(1);
      assertThat(relay.relayBatch()).isZero();
      assertThat(telemetry.exporter.getFinishedSpanItems()).hasSize(2);
    }

    var records = consume(recipient, 2);
    assertThat(records).extracting(ConsumerRecord::key).containsOnly(recipient.toString());
    assertThat(records.get(0).value()).contains("\"eventType\": \"NotificationCreated\"");
    assertThat(records.get(1).value()).contains("\"eventType\": \"NotificationRead\"");
    assertThat(records.get(0).headers().lastHeader("traceparent")).isNotNull();
    assertThat(records.get(0).value()).doesNotContain("traceparent").doesNotContain("trace_id");
    assertThat(
            jdbc.queryForList(
                "SELECT state FROM outbox_event ORDER BY aggregate_version", String.class))
        .containsExactly("PUBLISHED", "PUBLISHED");
  }

  @Test
  void unreachableBrokerLeavesTheEventPendingAndLaterDeliveryKeepsItsId() throws IOException {
    var recipient = UUID.fromString("00000000-0000-4000-8000-000000000d03");
    recorder.created(
        UUID.fromString("00000000-0000-4000-8000-000000000d04"), recipient, "LOGIN_SUCCEEDED", 1);
    var eventId = stored("event_id::text");

    try (var unreachable =
        new KafkaEventPublisher("127.0.0.1:" + closedPort(), NotificationTelemetry.noop(), TOPIC)) {
      assertThat(relay(unreachable, NOW).relayBatch()).isZero();
    }

    assertThat(stored("state")).isEqualTo("PENDING");
    assertThat(stored("attempts::text")).isEqualTo("1");
    assertThat(stored("(published_at IS NULL)::text")).isEqualTo("true");

    try (var publisher =
        new KafkaEventPublisher(kafka.getBootstrapServers(), NotificationTelemetry.noop(), TOPIC)) {
      assertThat(relay(publisher, NOW.plusSeconds(1)).relayBatch()).isEqualTo(1);
    }

    assertThat(consume(recipient, 1))
        .singleElement()
        .satisfies(record -> assertThat(record.value()).contains(eventId));
    assertThat(stored("state")).isEqualTo("PUBLISHED");
  }

  @Test
  void theRelayFailsFastWithoutATopicOrABroker() {
    assertThatThrownBy(
            () ->
                new KafkaEventPublisher(
                    kafka.getBootstrapServers(), NotificationTelemetry.noop(), " "))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("topic");
    assertThatThrownBy(() -> new KafkaEventPublisher("", NotificationTelemetry.noop(), TOPIC))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("bootstrap");
  }

  private static List<ConsumerRecord<String, String>> consume(UUID recipient, int expected) {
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
                  if (recipient.toString().equals(record.key())) {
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
