package ec.gob.sumak.config.adapter.out;

import ec.gob.sumak.config.application.OutboxRelayService;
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
@ConditionalOnProperty(name = "sumak.config.outbox.relay.enabled", havingValue = "true")
@EnableScheduling
class OutboxRelayConfiguration {
  private static final int BATCH_SIZE = 10;
  // Longer than a whole batch of timed-out deliveries.
  private static final Duration LEASE = Duration.ofMinutes(2);

  @Bean
  KafkaEventPublisher kafkaEventPublisher(
      @Value("${sumak.config.outbox.kafka.bootstrap-servers:}") String bootstrapServers) {
    return new KafkaEventPublisher(bootstrapServers);
  }

  @Bean
  OutboxRelayService outboxRelayService(DataSource dataSource, KafkaEventPublisher publisher) {
    return new OutboxRelayService(
        new PostgresOutboxStore(dataSource), publisher, Clock.systemUTC(), BATCH_SIZE, LEASE);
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

    @Scheduled(fixedDelayString = "${sumak.config.outbox.relay.delay:PT1S}")
    void run() {
      relay.relayBatch();
    }
  }
}
