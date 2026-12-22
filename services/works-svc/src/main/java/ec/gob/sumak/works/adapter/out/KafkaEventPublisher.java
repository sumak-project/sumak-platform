package ec.gob.sumak.works.adapter.out;

import ec.gob.sumak.messaging.KafkaTracing;
import ec.gob.sumak.messaging.OutboxKafkaSender;
import ec.gob.sumak.works.adapter.WorksTelemetry;
import ec.gob.sumak.works.application.port.EventPublicationException;
import ec.gob.sumak.works.application.port.EventPublisher;
import ec.gob.sumak.works.application.port.OutboxMessage;
import java.util.Set;
import org.apache.kafka.clients.producer.Producer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Sends the stored payload to the topic of {@code contracts/events/works-v1.asyncapi.yaml}. */
public final class KafkaEventPublisher implements EventPublisher, AutoCloseable {
  static final String TOPIC = "sumak.works.work-published.v1";
  private static final Logger LOG = LoggerFactory.getLogger(KafkaEventPublisher.class);

  private final Producer<String, String> producer;
  private final OutboxKafkaSender<OutboxMessage> sender;

  public KafkaEventPublisher(String bootstrapServers, WorksTelemetry telemetry) {
    if (bootstrapServers == null || bootstrapServers.isBlank()) {
      LOG.atError()
          .addKeyValue("operation", "kafka_start")
          .addKeyValue("error_code", "OUTBOX_BOOTSTRAP_MISSING")
          .log("outbox relay is enabled without Kafka bootstrap servers");
      throw new IllegalArgumentException("Kafka bootstrap servers are required by the relay");
    }
    LOG.atInfo()
        .addKeyValue("operation", "kafka_start")
        .log("Kafka producer configured for topic {}", TOPIC);
    this.producer = OutboxKafkaSender.producer(bootstrapServers);
    this.sender =
        new OutboxKafkaSender<>(
            LOG,
            new KafkaTracing(telemetry::start, telemetry::mdc, telemetry::inject),
            TOPIC,
            Set.of(PostgresOutboxStore.EVENT_TYPE),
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
