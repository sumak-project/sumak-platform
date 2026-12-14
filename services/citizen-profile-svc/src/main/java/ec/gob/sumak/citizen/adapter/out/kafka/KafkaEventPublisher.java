package ec.gob.sumak.citizen.adapter.out.kafka;

import ec.gob.sumak.citizen.adapter.CitizenTelemetry;
import ec.gob.sumak.citizen.application.DeploymentEnvironment;
import ec.gob.sumak.citizen.application.ProfileEventRecorder;
import ec.gob.sumak.citizen.application.port.EventPublicationException;
import ec.gob.sumak.citizen.application.port.EventPublisher;
import ec.gob.sumak.citizen.application.port.OutboxMessage;
import ec.gob.sumak.messaging.KafkaTracing;
import ec.gob.sumak.messaging.OutboxKafkaSender;
import java.util.Set;
import org.apache.kafka.clients.producer.Producer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends the stored envelope to {@code {environment}.sumak.citizen_profile.restricted.v1}, keyed by
 * the aggregate reference. Synchronous send: it returns only after the broker acknowledged
 * (acks=all, idempotent producer). The W3C {@code traceparent} travels as a record header, never in
 * the payload. Request and delivery timeouts bound every attempt; retry is the relay's persisted
 * backoff.
 */
public final class KafkaEventPublisher implements EventPublisher, AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(KafkaEventPublisher.class);
  private static final Set<String> EVENT_TYPES =
      Set.of(
          ProfileEventRecorder.COMPLETED_EVENT,
          ProfileEventRecorder.UPDATED_EVENT,
          ProfileEventRecorder.CONSENT_CHANGED);

  private final Producer<String, String> producer;
  private final OutboxKafkaSender<OutboxMessage> sender;

  public static String topicFor(String environment) {
    return DeploymentEnvironment.normalize(environment) + ".sumak.citizen_profile.restricted.v1";
  }

  public KafkaEventPublisher(
      String bootstrapServers, CitizenTelemetry telemetry, String environment) {
    if (bootstrapServers == null || bootstrapServers.isBlank()) {
      throw new IllegalArgumentException("Kafka bootstrap servers are required by the relay");
    }
    String topic = topicFor(environment);
    LOG.atInfo()
        .addKeyValue("operation", "kafka_start")
        .log("Kafka producer configured for topic {}", topic);
    this.producer = OutboxKafkaSender.producer(bootstrapServers);
    this.sender =
        new OutboxKafkaSender<>(
            LOG,
            new KafkaTracing(telemetry::start, telemetry::mdc, telemetry::inject),
            topic,
            EVENT_TYPES,
            cause -> new EventPublicationException("event was not acknowledged", cause));
  }

  @Override
  public void publish(OutboxMessage message) {
    sender.publish(producer, message);
  }

  @Override
  public void close() {
    sender.close(producer);
  }
}
