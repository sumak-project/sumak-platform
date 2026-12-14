package ec.gob.sumak.citizen.adapter.in.kafka;

import ec.gob.sumak.citizen.adapter.CitizenTelemetry;
import ec.gob.sumak.citizen.application.IdentityLinkedUseCase;
import ec.gob.sumak.citizen.application.port.ProfileStoreException;
import ec.gob.sumak.observability.SumakObservability;
import ec.gob.sumak.resilience.CircuitBreakerConfig;
import ec.gob.sumak.resilience.Idempotency;
import ec.gob.sumak.resilience.OperationTimeoutException;
import ec.gob.sumak.resilience.Policy;
import ec.gob.sumak.resilience.ResiliencePipeline;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import ec.gob.sumak.resilience.RetryConfig;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * Wires the IdentityLinked consumer. Off by default ({@code CITIZEN_KAFKA_ENABLED}); when on, the
 * broker address is required. The apply operation is idempotent through the inbox, so it may use
 * retry: retry (outermost, backoff with jitter), circuit breaker, timeout per attempt.
 */
@Configuration(proxyBeanMethods = false)
@Profile("!migration")
@ConditionalOnProperty(name = "sumak.citizen.kafka.enabled", havingValue = "true")
class KafkaConsumerConfiguration {
  private static final Logger LOG = LoggerFactory.getLogger(KafkaConsumerConfiguration.class);

  /** Only database failures and timeouts are transient; a wrong event never is. */
  static boolean isTransient(Throwable failure) {
    return !IdentityLinkedProcessor.isPermanent(failure);
  }

  static boolean countsForBreaker(Throwable failure) {
    return failure instanceof ProfileStoreException || failure instanceof OperationTimeoutException;
  }

  @Bean
  KafkaTopics identityKafkaTopics(@Value("${SUMAK_ENV:dev}") String environment) {
    return KafkaTopics.forEnvironment(environment);
  }

  @Bean(destroyMethod = "close")
  KafkaDeadLetterPublisher kafkaDeadLetterPublisher(
      @Value("${sumak.citizen.kafka.bootstrap-servers:}") String bootstrapServers,
      KafkaTopics topics) {
    return new KafkaDeadLetterPublisher(
        requireBootstrap(bootstrapServers), topics.deadLetter(), Clock.systemUTC());
  }

  @Bean
  IdentityLinkedConsumer identityLinkedConsumer(
      IdentityLinkedUseCase useCase,
      KafkaDeadLetterPublisher deadLetters,
      CitizenTelemetry telemetry,
      SumakObservability observability,
      KafkaTopics topics,
      @Value("${sumak.citizen.kafka.bootstrap-servers:}") String bootstrapServers,
      @Value("${sumak.citizen.kafka.apply-timeout:PT5S}") Duration timeout,
      @Value("${sumak.citizen.kafka.apply-retry-attempts:3}") int attempts,
      @Value("${sumak.citizen.kafka.breaker-failure-threshold:5}") int failureThreshold,
      @Value("${sumak.citizen.kafka.breaker-open-duration:PT30S}") Duration openDuration,
      @Value("${sumak.citizen.kafka.pause-duration:PT30S}") Duration pauseDuration) {
    Policy applyPolicy =
        ResiliencePipeline.builder("citizen-identity-linked-apply", Idempotency.IDEMPOTENT)
            .telemetry(ResilienceTelemetry.of(observability))
            .retry(
                new RetryConfig(
                    attempts,
                    Duration.ofMillis(200),
                    2.0,
                    Duration.ofSeconds(2),
                    KafkaConsumerConfiguration::isTransient))
            .circuitBreaker(
                new CircuitBreakerConfig(
                    failureThreshold,
                    openDuration,
                    2,
                    KafkaConsumerConfiguration::countsForBreaker))
            .timeout(timeout)
            .build();
    var processor = new IdentityLinkedProcessor(useCase, applyPolicy, deadLetters, telemetry);
    var consumer =
        new KafkaConsumer<String, byte[]>(
            Map.<String, Object>of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                requireBootstrap(bootstrapServers),
                ConsumerConfig.GROUP_ID_CONFIG,
                topics.environment() + ".citizen-profile-svc",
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
        .log(
            "IdentityLinked consumer configured topic={} dlq={} retry_attempts={}",
            topics.source(),
            topics.deadLetter(),
            attempts);
    return new IdentityLinkedConsumer(
        consumer, processor, topics.source(), pauseDuration, Clock.systemUTC());
  }

  private static String requireBootstrap(String bootstrapServers) {
    if (bootstrapServers == null || bootstrapServers.isBlank()) {
      throw new IllegalStateException(
          "CITIZEN_KAFKA_BOOTSTRAP_SERVERS is required when the Kafka consumer is enabled");
    }
    return bootstrapServers;
  }
}
