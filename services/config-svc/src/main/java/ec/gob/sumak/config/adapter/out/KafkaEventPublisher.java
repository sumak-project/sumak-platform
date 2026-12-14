package ec.gob.sumak.config.adapter.out;

import ec.gob.sumak.config.adapter.ConfigTelemetry;
import ec.gob.sumak.config.application.port.EventPublicationException;
import ec.gob.sumak.config.application.port.EventPublisher;
import ec.gob.sumak.config.application.port.OutboxMessage;
import ec.gob.sumak.messaging.KafkaTracing;
import ec.gob.sumak.messaging.OutboxKafkaSender;
import java.util.Set;
import org.apache.kafka.clients.producer.Producer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Sends the stored payload to the topic of {@code contracts/events/config-v1.asyncapi.yaml}. */
public final class KafkaEventPublisher implements EventPublisher, AutoCloseable {
  static final String TOPIC = "sumak.config.configuration-rule-published.v1";
  private static final String EVENT_TYPE = "ConfigurationRulePublished";
  private static final Logger LOG = LoggerFactory.getLogger(KafkaEventPublisher.class);

  private final Producer<String, String> producer;
  private final OutboxKafkaSender<OutboxMessage> sender;

  public KafkaEventPublisher(String bootstrapServers) {
    this(bootstrapServers, ConfigTelemetry.noop());
  }

  public KafkaEventPublisher(String bootstrapServers, ConfigTelemetry telemetry) {
    if (bootstrapServers == null || bootstrapServers.isBlank()) {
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
            Set.of(EVENT_TYPE),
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
