package ec.gob.sumak.geo.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.geo.GeoServiceApplication;
import ec.gob.sumak.geo.Samples;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;

/** The booted service: IncidentReported in, result or dead letter out. */
class GeoEventFlowIT {
  private static final String SOURCE = "dev.sumak.incident.incident-reported.v1";
  private static final String VALIDATED = "dev.sumak.geo.location-validated.v1";
  private static final String DEAD_LETTER = "dev.sumak.geo.incident-reported.dlq.v1";

  private static PostgreSQLContainer<?> postgres;
  private static KafkaContainer kafka;
  private static ConfigurableApplicationContext context;

  @BeforeAll
  static void start() throws Exception {
    postgres = GeoDatabase.start();
    kafka = new KafkaContainer("apache/kafka:4.1.1");
    kafka.start();
    try (var admin =
        Admin.create(
            Map.<String, Object>of(
                AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers()))) {
      admin
          .createTopics(
              List.of(SOURCE, VALIDATED, DEAD_LETTER).stream()
                  .map(topic -> new NewTopic(topic, 1, (short) 1))
                  .toList())
          .all()
          .get();
    }
    context =
        SpringApplication.run(
            GeoServiceApplication.class,
            "--server.port=0",
            "--sumak.geo.grpc.port=0",
            "--GEO_DB_URL=" + GeoDatabase.url(postgres),
            "--GEO_DB_USERNAME=" + GeoDatabase.RUNTIME_USER,
            "--GEO_DB_PASSWORD=" + GeoDatabase.RUNTIME_PASSWORD,
            "--sumak.geo.kafka.enabled=true",
            "--sumak.geo.kafka.bootstrap-servers=" + kafka.getBootstrapServers(),
            "--sumak.geo.outbox.relay.enabled=true");
  }

  @AfterAll
  static void stop() {
    context.close();
    kafka.stop();
    postgres.stop();
  }

  @Test
  void reportedIncidentIsValidatedAndABrokenOneIsDeadLettered() throws Exception {
    UUID incident = UUID.randomUUID();
    byte[] broken = "not json".getBytes(StandardCharsets.UTF_8);
    try (var producer =
        new KafkaProducer<>(
            Map.<String, Object>of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers()),
            new StringSerializer(),
            new ByteArraySerializer())) {
      byte[] valid = Samples.incidentReported(UUID.randomUUID(), incident);
      producer.send(new ProducerRecord<>(SOURCE, incident.toString(), valid)).get();
      producer.send(new ProducerRecord<>(SOURCE, "broken", broken)).get();
    }

    var result = first(VALIDATED);
    assertThat(result.key()).isEqualTo(incident.toString());
    assertThat(result.value()).contains(incident.toString()).doesNotContain("latitude");
    assertThat(first(DEAD_LETTER).value()).isEqualTo("not json");
  }

  private static ConsumerRecord<String, String> first(String topic) {
    try (var consumer =
        new KafkaConsumer<>(
            Map.<String, Object>of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG,
                "it-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                "earliest"),
            new StringDeserializer(),
            new StringDeserializer())) {
      consumer.subscribe(List.of(topic));
      long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
      while (System.nanoTime() < deadline) {
        for (var record : consumer.poll(Duration.ofMillis(500))) {
          return record;
        }
      }
    }
    throw new AssertionError("no record on " + topic);
  }
}
