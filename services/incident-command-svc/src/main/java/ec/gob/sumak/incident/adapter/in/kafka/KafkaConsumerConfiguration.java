package ec.gob.sumak.incident.adapter.in.kafka;

import ec.gob.sumak.incident.adapter.IncidentTelemetry;
import ec.gob.sumak.incident.adapter.IncidentTopics;
import ec.gob.sumak.incident.application.LocationResult;
import ec.gob.sumak.incident.application.LocationResultService;
import ec.gob.sumak.messaging.KafkaDeadLetterSender;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("!migration")
@ConditionalOnExpression("!'${sumak.incident.kafka.bootstrap-servers:}'.isBlank()")
class KafkaConsumerConfiguration {
  private static final Logger LOG = LoggerFactory.getLogger(KafkaConsumerConfiguration.class);

  @Bean(destroyMethod = "close")
  KafkaDeadLetterSender locationDeadLetterSender(
      @Value("${sumak.incident.kafka.bootstrap-servers}") String bootstrapServers,
      @Value("${sumak.incident.kafka.dlq-topic}") String dlqTopic,
      @Value("${SUMAK_ENV:dev}") String environment) {
    return KafkaDeadLetterSender.connect(
        bootstrapServers,
        new KafkaDeadLetterSender.Origin(
            LOG, "incident-svc", IncidentTopics.qualify(environment, dlqTopic), Clock.systemUTC()));
  }

  @Bean
  LocationResultConsumer locationResultConsumer(
      LocationResultService service,
      KafkaDeadLetterSender deadLetters,
      IncidentTelemetry telemetry,
      @Value("${sumak.incident.kafka.bootstrap-servers}") String bootstrapServers,
      @Value("${sumak.incident.kafka.group-id}") String groupId,
      @Value("${sumak.incident.kafka.location-validated-topic}") String validatedAddress,
      @Value("${sumak.incident.kafka.location-rejected-topic}") String rejectedAddress,
      @Value("${SUMAK_ENV:dev}") String environment,
      @Value("${sumak.incident.kafka.pause-duration:PT30S}") Duration pauseDuration) {
    String validatedTopic = IncidentTopics.qualify(environment, validatedAddress);
    String rejectedTopic = IncidentTopics.qualify(environment, rejectedAddress);
    var processor =
        new LocationResultProcessor(
            service,
            deadLetters::send,
            telemetry,
            Map.of(
                validatedTopic, LocationResult.VALIDATED, rejectedTopic, LocationResult.REJECTED));
    var consumer =
        new KafkaConsumer<String, byte[]>(
            Map.<String, Object>of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                bootstrapServers,
                ConsumerConfig.GROUP_ID_CONFIG,
                groupId,
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG,
                false,
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                "earliest",
                ConsumerConfig.ISOLATION_LEVEL_CONFIG,
                "read_committed",
                ConsumerConfig.MAX_POLL_RECORDS_CONFIG,
                20,
                ConsumerConfig.REQUEST_TIMEOUT_MS_CONFIG,
                5000,
                ConsumerConfig.DEFAULT_API_TIMEOUT_MS_CONFIG,
                5000),
            new StringDeserializer(),
            new ByteArrayDeserializer());
    LOG.atInfo()
        .addKeyValue("operation", "kafka_consumer_config")
        .log("Location-result consumer configured group={}", groupId);
    return new LocationResultConsumer(
        consumer,
        processor,
        List.of(validatedTopic, rejectedTopic),
        pauseDuration,
        Clock.systemUTC());
  }
}
