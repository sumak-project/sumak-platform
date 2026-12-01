package ec.gob.sumak.identity.infrastructure.config;

import ec.gob.sumak.identity.application.OutboxRelayService;
import ec.gob.sumak.identity.infrastructure.messaging.KafkaEventPublisher;
import ec.gob.sumak.identity.infrastructure.persistence.JdbcOutboxStore;
import java.time.Clock;
import java.time.Duration;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Off unless explicitly enabled: events stay pending where no broker exists. */
@Configuration(proxyBeanMethods = false)
@Profile("!migration")
@ConditionalOnProperty(name = "sumak.identity.outbox.relay.enabled", havingValue = "true")
@EnableScheduling
class OutboxRelayConfiguration {
  private static final int BATCH_SIZE = 10;
  // Longer than a whole batch of timed-out deliveries.
  private static final Duration LEASE = Duration.ofMinutes(2);

  @Bean
  KafkaEventPublisher kafkaEventPublisher(
      @Value("${sumak.identity.outbox.kafka.bootstrap-servers:}") String bootstrapServers) {
    return new KafkaEventPublisher(bootstrapServers);
  }

  @Bean
  OutboxRelayService outboxRelayService(DataSource dataSource, KafkaEventPublisher publisher) {
    return new OutboxRelayService(
        new JdbcOutboxStore(dataSource), publisher, Clock.systemUTC(), BATCH_SIZE, LEASE);
  }

  @Bean
  OutboxRelaySchedule outboxRelaySchedule(OutboxRelayService relay) {
    return new OutboxRelaySchedule(relay);
  }

  static final class OutboxRelaySchedule {
    private final OutboxRelayService relay;

    OutboxRelaySchedule(OutboxRelayService relay) {
      this.relay = relay;
    }

    @Scheduled(fixedDelayString = "${sumak.identity.outbox.relay.delay:PT1S}")
    void run() {
      relay.relayBatch();
    }
  }
}
