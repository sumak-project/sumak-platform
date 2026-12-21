package ec.gob.sumak.incident.adapter.out;

import ec.gob.sumak.incident.adapter.IncidentTelemetry;
import ec.gob.sumak.incident.adapter.IncidentTopics;
import ec.gob.sumak.incident.application.OutboxRelayService;
import ec.gob.sumak.logging.CorrelationId;
import ec.gob.sumak.messaging.OutboxKafkaSender;
import io.opentelemetry.api.trace.SpanKind;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@Profile("!migration")
@ConditionalOnProperty(name = "sumak.incident.outbox.relay.enabled", havingValue = "true")
@EnableScheduling
class OutboxRelayConfiguration {
  private static final int BATCH_SIZE = 10;
  // Longer than a whole batch of timed-out deliveries.
  private static final Duration LEASE = Duration.ofMinutes(2);

  @Bean(destroyMethod = "close")
  KafkaEventPublisher outboxKafkaEventPublisher(
      @Value("${sumak.incident.outbox.kafka.bootstrap-servers:}") String bootstrapServers,
      @Value("${sumak.incident.outbox.reported-topic}") String reportedTopic,
      @Value("${sumak.incident.outbox.status-changed-topic}") String statusChangedTopic,
      @Value("${SUMAK_ENV:dev}") String environment,
      IncidentTelemetry telemetry) {
    if (bootstrapServers.isBlank()) {
      throw new IllegalStateException("Kafka bootstrap servers are required by the relay");
    }
    return new KafkaEventPublisher(
        OutboxKafkaSender.producer(bootstrapServers),
        telemetry,
        IncidentTopics.qualify(environment, reportedTopic),
        IncidentTopics.qualify(environment, statusChangedTopic));
  }

  @Bean
  OutboxRelayService outboxRelayService(PostgresOutboxStore store, KafkaEventPublisher publisher) {
    return new OutboxRelayService(store, publisher, Clock.systemUTC(), BATCH_SIZE, LEASE);
  }

  @Bean
  OutboxRelaySchedule outboxRelaySchedule(OutboxRelayService relay, IncidentTelemetry telemetry) {
    return new OutboxRelaySchedule(relay, telemetry);
  }

  static final class OutboxRelaySchedule {
    private static final Logger LOG = LoggerFactory.getLogger(OutboxRelaySchedule.class);
    private final OutboxRelayService relay;
    private final IncidentTelemetry telemetry;

    OutboxRelaySchedule(OutboxRelayService relay, IncidentTelemetry telemetry) {
      this.relay = relay;
      this.telemetry = telemetry;
    }

    @Scheduled(fixedDelayString = "${sumak.incident.outbox.relay.delay:PT1S}")
    void run() {
      try (var scope = CorrelationId.open(null)) {
        var span = telemetry.start("relay_outbox", SpanKind.INTERNAL, null);
        try (var current = span.makeCurrent();
            var mdc = telemetry.mdc(span)) {
          relay.relayBatch();
        } catch (RuntimeException failure) {
          IncidentTelemetry.fail(span, failure);
          LOG.atError()
              .addKeyValue("operation", "relay_outbox")
              .addKeyValue("error_code", "RELAY_PASS_FAILED")
              .log("outbox relay pass failed: {}", failure.getClass().getSimpleName());
        } finally {
          span.end();
        }
      }
    }
  }
}
