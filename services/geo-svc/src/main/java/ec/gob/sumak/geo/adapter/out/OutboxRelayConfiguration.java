package ec.gob.sumak.geo.adapter.out;

import ec.gob.sumak.geo.adapter.GeoTelemetry;
import ec.gob.sumak.geo.adapter.out.kafka.KafkaValidationPublisher;
import ec.gob.sumak.logging.CorrelationId;
import ec.gob.sumak.messaging.OutboxRelay;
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

/** Off unless enabled: results stay pending where no broker exists. */
@Configuration(proxyBeanMethods = false)
@Profile("!migration")
@ConditionalOnProperty(name = "sumak.geo.outbox.relay.enabled", havingValue = "true")
@EnableScheduling
class OutboxRelayConfiguration {
  private static final int BATCH_SIZE = 10;
  // Longer than a whole batch of timed-out deliveries (10 x 4 s delivery timeout).
  private static final Duration LEASE = Duration.ofMinutes(2);

  @Bean(destroyMethod = "close")
  KafkaValidationPublisher kafkaValidationPublisher(
      @Value("${sumak.geo.outbox.kafka.bootstrap-servers:}") String bootstrapServers,
      @Value("${SUMAK_ENV:dev}") String environment,
      GeoTelemetry telemetry) {
    return new KafkaValidationPublisher(bootstrapServers, telemetry, environment);
  }

  @Bean
  OutboxRelaySchedule outboxRelaySchedule(
      PostgresOutboxStore store, KafkaValidationPublisher publisher, GeoTelemetry telemetry) {
    var relay =
        new OutboxRelay<OutboxMessage>(
            LoggerFactory.getLogger(OutboxRelaySchedule.class),
            store,
            message -> publisher.publish(message),
            KafkaValidationPublisher.NotAcknowledgedException.class,
            Clock.systemUTC(),
            new OutboxRelay.Batch(BATCH_SIZE, LEASE));
    return new OutboxRelaySchedule(relay, telemetry);
  }

  static final class OutboxRelaySchedule {
    private static final Logger LOG = LoggerFactory.getLogger(OutboxRelaySchedule.class);

    private final OutboxRelay<OutboxMessage> relay;
    private final GeoTelemetry telemetry;

    OutboxRelaySchedule(OutboxRelay<OutboxMessage> relay, GeoTelemetry telemetry) {
      this.relay = relay;
      this.telemetry = telemetry;
    }

    @Scheduled(fixedDelayString = "${sumak.geo.outbox.relay.delay:PT1S}")
    void run() {
      try (var correlation = CorrelationId.open(null)) {
        var span = telemetry.start("relay_outbox", SpanKind.INTERNAL, null);
        try (var current = span.makeCurrent();
            var mdc = telemetry.mdc(span)) {
          relay.relayBatch();
        } catch (RuntimeException failure) {
          GeoTelemetry.fail(span, failure);
          LOG.atError()
              .addKeyValue("operation", "relay_outbox")
              .addKeyValue("error_code", "RELAY_FAILED")
              .log("relay pass failed: {}", failure.getClass().getSimpleName());
        } finally {
          span.end();
        }
      }
    }
  }
}
