package ec.gob.sumak.config.adapter.out;

import ec.gob.sumak.config.adapter.ConfigTelemetry;
import ec.gob.sumak.config.application.OutboxRelayService;
import ec.gob.sumak.logging.CorrelationId;
import io.opentelemetry.api.trace.SpanKind;
import java.time.Clock;
import java.time.Duration;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
      @Value("${sumak.config.outbox.kafka.bootstrap-servers:}") String bootstrapServers,
      ConfigTelemetry telemetry) {
    return new KafkaEventPublisher(bootstrapServers, telemetry);
  }

  @Bean
  OutboxRelayService outboxRelayService(DataSource dataSource, KafkaEventPublisher publisher) {
    return new OutboxRelayService(
        new PostgresOutboxStore(dataSource), publisher, Clock.systemUTC(), BATCH_SIZE, LEASE);
  }

  @Bean
  OutboxRelaySchedule outboxRelaySchedule(OutboxRelayService relay, ConfigTelemetry telemetry) {
    return new OutboxRelaySchedule(relay, telemetry);
  }

  static final class OutboxRelaySchedule {
    private static final Logger LOG = LoggerFactory.getLogger(OutboxRelaySchedule.class);

    private final OutboxRelayService relay;
    private final ConfigTelemetry telemetry;

    OutboxRelaySchedule(OutboxRelayService relay, ConfigTelemetry telemetry) {
      this.relay = relay;
      this.telemetry = telemetry;
    }

    @Scheduled(fixedDelayString = "${sumak.config.outbox.relay.delay:PT1S}")
    void run() {
      // Each pass is a unit of work of its own, so it gets its own correlation id.
      try (var scope = CorrelationId.open(null)) {
        var span = telemetry.start("relay_outbox", SpanKind.INTERNAL, null);
        try (var current = span.makeCurrent();
            var mdc = telemetry.mdc(span)) {
          relay.relayBatch();
        } catch (RuntimeException failure) {
          ConfigTelemetry.fail(span, failure);
          throw failure;
        } finally {
          span.end();
        }
      } catch (RuntimeException failure) {
        LOG.atError()
            .addKeyValue("operation", "relay_outbox")
            .addKeyValue("error_code", "RELAY_PASS_FAILED")
            .log("outbox relay pass failed: {}", failure.getClass().getSimpleName());
      }
    }
  }
}
