package ec.gob.sumak.notification.adapter.in.kafka;

import ec.gob.sumak.notification.adapter.NotificationTelemetry;
import ec.gob.sumak.notification.application.ProcessDomainEventService;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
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

/**
 * Wires the domain-event consumer. It exists only when {@code NOTIFICATION_KAFKA_BOOTSTRAP_SERVERS}
 * is set and {@code NOTIFICATION_KAFKA_ENABLED} is not {@code false}; with no broker the service
 * runs as a gRPC-only inbox. The application service applies the resilience policy (retry with
 * backoff and jitter, circuit breaker, timeout) around the transaction.
 */
@Configuration(proxyBeanMethods = false)
@Profile("!migration")
@ConditionalOnExpression(
    "!'${sumak.notification.kafka.bootstrap-servers:}'.isBlank()"
        + " and '${sumak.notification.kafka.enabled:true}' == 'true'")
class KafkaConsumerConfiguration {
  private static final Logger LOG = LoggerFactory.getLogger(KafkaConsumerConfiguration.class);

  @Bean(destroyMethod = "close")
  KafkaDeadLetterPublisher kafkaDeadLetterPublisher(
      @Value("${sumak.notification.kafka.bootstrap-servers}") String bootstrapServers,
      @Value("${sumak.notification.kafka.dlq-topic:}") String dlqTopic) {
    if (dlqTopic.isBlank()) {
      throw new IllegalStateException(
          "NOTIFICATION_KAFKA_DLQ_TOPIC is required with Kafka enabled");
    }
    return new KafkaDeadLetterPublisher(bootstrapServers, dlqTopic, Clock.systemUTC());
  }

  @Bean
  DomainEventConsumer domainEventConsumer(
      ProcessDomainEventService service,
      KafkaDeadLetterPublisher deadLetters,
      NotificationTelemetry telemetry,
      @Value("${sumak.notification.kafka.bootstrap-servers}") String bootstrapServers,
      @Value("${sumak.notification.kafka.group-id:notification-svc}") String groupId,
      @Value("${sumak.notification.kafka.topics}") String topicList,
      @Value("${sumak.notification.kafka.pause-duration:PT30S}") Duration pauseDuration) {
    List<String> topics =
        Arrays.stream(topicList.split(",")).map(String::trim).filter(t -> !t.isEmpty()).toList();
    if (topics.isEmpty()) {
      throw new IllegalStateException("NOTIFICATION_KAFKA_TOPICS must list at least one topic");
    }
    var processor = new DomainEventRecordProcessor(service, deadLetters, telemetry);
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
        .log("Domain-event consumer configured topics={} group={}", topics.size(), groupId);
    return new DomainEventConsumer(consumer, processor, topics, pauseDuration, Clock.systemUTC());
  }
}
