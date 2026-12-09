package ec.gob.sumak.citizen.adapter.in.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.citizen.adapter.CitizenTelemetry;
import ec.gob.sumak.citizen.adapter.out.CitizenDatabase;
import ec.gob.sumak.citizen.adapter.out.CitizenTestWiring;
import ec.gob.sumak.citizen.application.ApplyIdentityLinkedService;
import ec.gob.sumak.citizen.logging.LogCapture;
import ec.gob.sumak.resilience.Idempotency;
import ec.gob.sumak.resilience.ResiliencePipeline;
import ec.gob.sumak.resilience.RetryConfig;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;

/**
 * Real PostgreSQL and Kafka: the consumer applies a fixture once, survives a replay, quarantines a
 * changed digest and pauses on a gap. Synthetic data only.
 */
@Timeout(240)
class IdentityLinkedConsumerKafkaIT {
  private static final KafkaTopics TOPICS = KafkaTopics.forEnvironment("dev");
  private static PostgreSQLContainer<?> postgres;
  private static KafkaContainer kafka;
  private static JdbcTemplate jdbc;
  private static ApplyIdentityLinkedService useCase;

  private IdentityLinkedConsumer consumer;
  private KafkaDeadLetterPublisher deadLetters;
  private LogCapture logs;
  private String topic;
  private String dlq;

  @BeforeAll
  static void start() throws Exception {
    postgres = new PostgreSQLContainer<>("postgres:16.16-alpine");
    postgres.start();
    CitizenDatabase.bootstrapRoles(postgres);
    CitizenDatabase.migrate(postgres);
    var dataSource = CitizenDatabase.runtimeDataSource(postgres);
    jdbc = new JdbcTemplate(dataSource);
    useCase = CitizenTestWiring.applyIdentityLinked(dataSource);
    kafka = new KafkaContainer("apache/kafka:4.1.1");
    kafka.start();
  }

  @AfterAll
  static void stop() {
    kafka.stop();
    postgres.stop();
  }

  @BeforeEach
  void startConsumer() throws Exception {
    logs = new LogCapture();
    jdbc.update("DELETE FROM processed_event");
    jdbc.update("DELETE FROM citizen_profile");
    String suffix = UUID.randomUUID().toString().substring(0, 8);
    topic = TOPICS.source() + "." + suffix;
    dlq = TOPICS.deadLetter() + "." + suffix;
    try (var admin =
        Admin.create(
            Map.<String, Object>of(
                AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers()))) {
      admin
          .createTopics(List.of(new NewTopic(topic, 1, (short) 1), new NewTopic(dlq, 1, (short) 1)))
          .all()
          .get();
    }
    deadLetters = new KafkaDeadLetterPublisher(kafka.getBootstrapServers(), dlq, Clock.systemUTC());
    var policy =
        ResiliencePipeline.builder("citizen-identity-linked-it", Idempotency.IDEMPOTENT)
            .retry(
                new RetryConfig(
                    2,
                    Duration.ofMillis(50),
                    2.0,
                    Duration.ofMillis(200),
                    KafkaConsumerConfiguration::isTransient))
            .timeout(Duration.ofSeconds(5))
            .build();
    var raw =
        new KafkaConsumer<String, byte[]>(
            Map.<String, Object>of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG,
                "it-" + suffix,
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG,
                false,
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                "earliest"),
            new StringDeserializer(),
            new ByteArrayDeserializer());
    consumer =
        new IdentityLinkedConsumer(
            raw,
            new IdentityLinkedProcessor(useCase, policy, deadLetters, CitizenTelemetry.noop()),
            topic,
            Duration.ofMillis(300),
            Clock.systemUTC());
    consumer.start();
  }

  @AfterEach
  void stopConsumer() {
    consumer.stop();
    deadLetters.close();
    logs.close();
  }

  private void send(byte[] value) throws Exception {
    try (var producer =
        new KafkaProducer<String, byte[]>(
            Map.<String, Object>of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers()),
            new StringSerializer(),
            new ByteArraySerializer())) {
      producer.send(new ProducerRecord<>(topic, "key", value)).get(10, TimeUnit.SECONDS);
    }
  }

  private static void eventually(java.util.function.BooleanSupplier condition) throws Exception {
    long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
    while (!condition.getAsBoolean()) {
      if (System.nanoTime() > deadline) {
        throw new AssertionError("condition not met in 30 s");
      }
      Thread.sleep(100);
    }
  }

  private int count(String table) {
    return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
  }

  private long committed() {
    try (var probe =
        new KafkaConsumer<String, byte[]>(
            Map.<String, Object>of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, consumerGroup()),
            new StringDeserializer(),
            new ByteArrayDeserializer())) {
      var offset =
          probe.committed(Set.of(new TopicPartition(topic, 0))).get(new TopicPartition(topic, 0));
      return offset == null ? 0 : offset.offset();
    }
  }

  private String consumerGroup() {
    return "it-" + topic.substring(topic.lastIndexOf('.') + 1);
  }

  private List<String> readDeadLetters() {
    var out = new ArrayList<String>();
    try (var probe =
        new KafkaConsumer<String, String>(
            Map.<String, Object>of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG,
                "probe-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                "earliest"),
            new StringDeserializer(),
            new StringDeserializer())) {
      probe.subscribe(List.of(dlq));
      long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
      while (out.isEmpty() && System.nanoTime() < deadline) {
        probe.poll(Duration.ofMillis(500)).forEach(r -> out.add(r.value()));
      }
    }
    return out;
  }

  @Test
  void aFixtureCreatesOnePendingProfileAndAReplayChangesNothing() throws Exception {
    UUID account = UUID.randomUUID();
    byte[] fixture = IdentityEnvelopes.linked(UUID.randomUUID(), account, "CITIZEN", "PENDING", 1);

    send(fixture);
    send(fixture);

    eventually(() -> committed() == 2);
    assertThat(count("citizen_profile")).isEqualTo(1);
    assertThat(count("processed_event")).isEqualTo(1);
    assertThat(jdbc.queryForObject("SELECT status FROM citizen_profile", String.class))
        .isEqualTo("PENDING");
    assertThat(readDeadLetters()).isEmpty();
  }

  @Test
  void aChangedDigestLandsInTheDeadLetterTopicWithoutPayloadAndIsLoggedAtError() throws Exception {
    UUID account = UUID.randomUUID();
    UUID eventId = UUID.randomUUID();
    send(IdentityEnvelopes.linked(eventId, account, "CITIZEN", "PENDING", 1));
    send(IdentityEnvelopes.linked(eventId, account, "CITIZEN", "ACTIVE", 1));

    var letters = readDeadLetters();

    assertThat(letters)
        .singleElement()
        .satisfies(
            body -> {
              assertThat(body)
                  .contains("EVENT_INTEGRITY")
                  .contains(eventId.toString())
                  .doesNotContain(account.toString())
                  .doesNotContain("payload");
            });
    eventually(() -> committed() == 2);
    assertThat(count("citizen_profile")).isEqualTo(1);
    assertThat(logs.output()).contains("\"level\":\"ERROR\"").contains("EVENT_INTEGRITY");
  }

  @Test
  void aGapPausesThePartitionLogsWarnAndCommitsNothing() throws Exception {
    UUID account = UUID.randomUUID();
    send(IdentityEnvelopes.linked(UUID.randomUUID(), account, "CITIZEN", "PENDING", 1));
    send(IdentityEnvelopes.linked(UUID.randomUUID(), account, "CITIZEN", "ACTIVE", 3));

    eventually(() -> logs.output().contains("VERSION_GAP"));

    assertThat(committed()).isEqualTo(1);
    assertThat(count("processed_event")).isEqualTo(1);
    assertThat(jdbc.queryForObject("SELECT identity_version FROM citizen_profile", Long.class))
        .isEqualTo(1L);
    assertThat(logs.output()).contains("\"level\":\"WARN\"").contains("paused");
  }
}
