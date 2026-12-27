package ec.gob.sumak.budget.query.kafka;

import ec.gob.sumak.budget.query.BudgetPublishedProjector;
import ec.gob.sumak.messaging.KafkaDeadLetterSender;
import ec.gob.sumak.observability.SumakObservability;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Off unless the read model and its consumer are enabled; every setting is injected. */
@Configuration(proxyBeanMethods = false)
@Profile("query & !migration")
@ConditionalOnProperty(name = "sumak.budget.read.kafka.enabled", havingValue = "true")
class BudgetPublishedConsumerConfiguration {
  private static final Logger LOG =
      LoggerFactory.getLogger(BudgetPublishedConsumerConfiguration.class);

  @Bean(destroyMethod = "close")
  KafkaDeadLetterSender budgetReadDeadLetters(
      @Value("${sumak.budget.read.kafka.bootstrap-servers:}") String bootstrapServers,
      @Value("${sumak.budget.read.kafka.dead-letter-topic}") String deadLetterTopic) {
    return KafkaDeadLetterSender.connect(
        requireBootstrap(bootstrapServers),
        new KafkaDeadLetterSender.Origin(
            LOG, "budget-svc.read", deadLetterTopic, Clock.systemUTC()));
  }

  @Bean
  BudgetPublishedConsumer budgetPublishedConsumer(
      BudgetPublishedProjector projector,
      @Qualifier("budgetReadDeadLetters") KafkaDeadLetterSender deadLetters,
      SumakObservability observability,
      @Value("${sumak.budget.read.kafka.bootstrap-servers:}") String bootstrapServers,
      @Value("${sumak.budget.read.kafka.topic}") String topic,
      @Value("${sumak.budget.read.kafka.group-id}") String groupId,
      @Value("${sumak.budget.read.kafka.pause-duration:PT30S}") Duration pauseDuration) {
    var consumer =
        new KafkaConsumer<>(
            Map.<String, Object>of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                requireBootstrap(bootstrapServers),
                ConsumerConfig.GROUP_ID_CONFIG,
                groupId,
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
        .log("Read-model consumer configured topic={} group={}", topic, groupId);
    var processor =
        new BudgetPublishedProcessor(
            projector,
            (record, code) -> deadLetters.send(new DeadLetter(record, code)),
            QueryTracing.of(observability));
    return new BudgetPublishedConsumer(
        consumer, processor, topic, pauseDuration, Clock.systemUTC());
  }

  private static String requireBootstrap(String bootstrapServers) {
    if (bootstrapServers == null || bootstrapServers.isBlank()) {
      LOG.atError()
          .addKeyValue("operation", "kafka_consumer_config")
          .addKeyValue("error_code", "READ_KAFKA_BOOTSTRAP_MISSING")
          .log("The read-model consumer is enabled without Kafka bootstrap servers");
      throw new IllegalStateException(
          "BUDGET_READ_KAFKA_BOOTSTRAP_SERVERS is required when the read consumer is enabled");
    }
    return bootstrapServers;
  }
}
