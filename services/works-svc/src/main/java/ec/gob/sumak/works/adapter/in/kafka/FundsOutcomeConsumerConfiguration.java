package ec.gob.sumak.works.adapter.in.kafka;

import ec.gob.sumak.messaging.KafkaDeadLetterSender;
import ec.gob.sumak.messaging.KafkaTracing;
import ec.gob.sumak.works.adapter.WorksTelemetry;
import ec.gob.sumak.works.application.ApplyFundsOutcomeService;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Properties;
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

/** Off unless the funds consumer is enabled; every setting is injected from the environment. */
@Configuration(proxyBeanMethods = false)
@Profile("command & !migration")
@ConditionalOnProperty(name = "sumak.works.funds.kafka.enabled", havingValue = "true")
class FundsOutcomeConsumerConfiguration {
  private static final Logger LOG =
      LoggerFactory.getLogger(FundsOutcomeConsumerConfiguration.class);

  @Bean(destroyMethod = "close")
  KafkaDeadLetterSender fundsOutcomeDeadLetters(
      @Value("${sumak.works.funds.kafka.bootstrap-servers:}") String bootstrapServers,
      @Value("${sumak.works.funds.kafka.dead-letter-topic}") String deadLetterTopic) {
    return KafkaDeadLetterSender.connect(
        required(bootstrapServers),
        new KafkaDeadLetterSender.Origin(
            LOG, "works-svc.funds", deadLetterTopic, Clock.systemUTC()));
  }

  @Bean
  FundsOutcomeConsumer fundsOutcomeConsumer(
      ApplyFundsOutcomeService application,
      @Qualifier("fundsOutcomeDeadLetters") KafkaDeadLetterSender deadLetters,
      WorksTelemetry telemetry,
      @Value("${sumak.works.funds.kafka.bootstrap-servers:}") String bootstrapServers,
      @Value("${sumak.works.funds.kafka.reserved-topic}") String reservedTopic,
      @Value("${sumak.works.funds.kafka.rejected-topic}") String rejectedTopic,
      @Value("${sumak.works.funds.kafka.group-id}") String groupId,
      @Value("${sumak.works.funds.kafka.pause-duration:PT30S}") Duration pauseDuration) {
    var settings = new Properties();
    settings.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, required(bootstrapServers));
    settings.put(ConsumerConfig.GROUP_ID_CONFIG, groupId);
    settings.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
    settings.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
    settings.put(ConsumerConfig.ISOLATION_LEVEL_CONFIG, "read_committed");
    settings.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, 20);
    settings.put(ConsumerConfig.REQUEST_TIMEOUT_MS_CONFIG, 5000);
    settings.put(ConsumerConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, 5000);
    var topics = List.of(reservedTopic, rejectedTopic);
    LOG.atInfo()
        .addKeyValue("operation", "funds_consumer_config")
        .log("Funds outcome consumer configured topics={} group={}", topics, groupId);
    var processor =
        new FundsOutcomeProcessor(
            application::apply,
            (record, code) -> deadLetters.send(QuarantinedFundsOutcome.of(record, code)),
            new KafkaTracing(telemetry::start, telemetry::mdc, telemetry::inject));
    return new FundsOutcomeConsumer(
        new KafkaConsumer<>(settings, new StringDeserializer(), new ByteArrayDeserializer()),
        processor,
        topics,
        pauseDuration,
        Clock.systemUTC());
  }

  private static String required(String bootstrapServers) {
    if (bootstrapServers == null || bootstrapServers.isBlank()) {
      LOG.atError()
          .addKeyValue("operation", "funds_consumer_config")
          .addKeyValue("error_code", "FUNDS_KAFKA_BOOTSTRAP_MISSING")
          .log("The funds consumer is enabled without Kafka bootstrap servers");
      throw new IllegalStateException(
          "WORKS_FUNDS_KAFKA_BOOTSTRAP_SERVERS is required when the funds consumer is enabled");
    }
    return bootstrapServers;
  }
}
