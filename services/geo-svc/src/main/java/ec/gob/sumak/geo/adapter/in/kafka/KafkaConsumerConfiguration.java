package ec.gob.sumak.geo.adapter.in.kafka;

import ec.gob.sumak.geo.adapter.GeoTelemetry;
import ec.gob.sumak.geo.application.ValidateIncidentLocationService;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("!migration")
@ConditionalOnProperty(name = "sumak.geo.kafka.enabled", havingValue = "true")
class KafkaConsumerConfiguration {
  private static final Logger LOG = LoggerFactory.getLogger(KafkaConsumerConfiguration.class);

  @Bean
  KafkaTopics geoConsumerTopics(@Value("${SUMAK_ENV:dev}") String environment) {
    return KafkaTopics.forEnvironment(environment);
  }

  @Bean(destroyMethod = "close")
  KafkaDeadLetterPublisher kafkaDeadLetterPublisher(
      @Value("${sumak.geo.kafka.bootstrap-servers:}") String bootstrapServers, KafkaTopics topics) {
    var producer =
        new KafkaProducer<>(
            Map.<String, Object>of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,
                requireBootstrap(bootstrapServers),
                ProducerConfig.ACKS_CONFIG,
                "all",
                ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG,
                true,
                ProducerConfig.MAX_BLOCK_MS_CONFIG,
                2000,
                ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG,
                2000,
                ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG,
                5000),
            new StringSerializer(),
            new ByteArraySerializer());
    return new KafkaDeadLetterPublisher(producer, topics.deadLetter());
  }

  @Bean
  IncidentReportedConsumer incidentReportedConsumer(
      ValidateIncidentLocationService service,
      KafkaDeadLetterPublisher deadLetters,
      GeoTelemetry telemetry,
      KafkaTopics topics,
      @Value("${sumak.geo.kafka.bootstrap-servers:}") String bootstrapServers,
      @Value("${sumak.geo.kafka.pause-duration:PT30S}") Duration pauseDuration) {
    var consumer =
        new KafkaConsumer<>(
            Map.<String, Object>of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                requireBootstrap(bootstrapServers),
                ConsumerConfig.GROUP_ID_CONFIG,
                topics.environment() + ".geo-svc",
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG,
                false,
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                "earliest",
                ConsumerConfig.ISOLATION_LEVEL_CONFIG,
                "read_committed",
                ConsumerConfig.MAX_POLL_RECORDS_CONFIG,
                50,
                ConsumerConfig.REQUEST_TIMEOUT_MS_CONFIG,
                5000,
                ConsumerConfig.DEFAULT_API_TIMEOUT_MS_CONFIG,
                5000),
            new StringDeserializer(),
            new ByteArrayDeserializer());
    LOG.atInfo()
        .addKeyValue("operation", "kafka_consumer_config")
        .log("Consumer configured topic={} dlq={}", topics.source(), topics.deadLetter());
    return new IncidentReportedConsumer(
        consumer,
        new IncidentReportedProcessor(service, deadLetters, telemetry),
        topics.source(),
        pauseDuration,
        Clock.systemUTC());
  }

  private static String requireBootstrap(String bootstrapServers) {
    if (bootstrapServers == null || bootstrapServers.isBlank()) {
      throw new IllegalStateException(
          "GEO_KAFKA_BOOTSTRAP_SERVERS is required when the Kafka consumer is enabled");
    }
    return bootstrapServers;
  }
}
