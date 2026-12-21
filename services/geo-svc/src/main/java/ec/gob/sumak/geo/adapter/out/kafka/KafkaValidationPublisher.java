package ec.gob.sumak.geo.adapter.out.kafka;

import ec.gob.sumak.geo.adapter.GeoTelemetry;
import ec.gob.sumak.geo.application.ValidationEvents;
import ec.gob.sumak.messaging.KafkaTracing;
import ec.gob.sumak.messaging.LeasedEvent;
import ec.gob.sumak.messaging.OutboxKafkaSender;
import java.util.Locale;
import java.util.Set;
import org.apache.kafka.clients.producer.Producer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** One topic per result, {@code {env}.} plus the address of {@code geo-v1.asyncapi.yaml}. */
public final class KafkaValidationPublisher implements AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(KafkaValidationPublisher.class);

  public static final class NotAcknowledgedException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    NotAcknowledgedException(Throwable cause) {
      super("event was not acknowledged", cause);
    }
  }

  private final Producer<String, String> producer;
  private final OutboxKafkaSender<LeasedEvent> validated;
  private final OutboxKafkaSender<LeasedEvent> rejected;

  public KafkaValidationPublisher(
      String bootstrapServers, GeoTelemetry telemetry, String environment) {
    if (bootstrapServers == null || bootstrapServers.isBlank()) {
      throw new IllegalArgumentException("Kafka bootstrap servers are required by the relay");
    }
    this.producer = OutboxKafkaSender.producer(bootstrapServers);
    this.validated = sender(telemetry, environment, ValidationEvents.VALIDATED);
    this.rejected = sender(telemetry, environment, ValidationEvents.REJECTED);
    LOG.atInfo().addKeyValue("operation", "kafka_start").log("Kafka producer configured");
  }

  public static String topicFor(String environment, String eventType) {
    String label = environment == null ? "dev" : environment.toLowerCase(Locale.ROOT);
    String known = Set.of("dev", "qa", "prod").contains(label) ? label : "dev";
    String name =
        ValidationEvents.VALIDATED.equals(eventType) ? "location-validated" : "location-rejected";
    return known + ".sumak.geo." + name + ".v1";
  }

  private static OutboxKafkaSender<LeasedEvent> sender(
      GeoTelemetry telemetry, String environment, String eventType) {
    return new OutboxKafkaSender<>(
        LOG,
        new KafkaTracing(telemetry::start, telemetry::mdc, telemetry::inject),
        topicFor(environment, eventType),
        Set.of(eventType),
        NotAcknowledgedException::new);
  }

  public void publish(LeasedEvent message) {
    var sender = ValidationEvents.VALIDATED.equals(message.eventType()) ? validated : rejected;
    sender.publish(producer, message);
  }

  @Override
  public void close() {
    validated.close(producer);
  }
}
