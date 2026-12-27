package ec.gob.sumak.works.adapter.out;

import ec.gob.sumak.messaging.KafkaTracing;
import ec.gob.sumak.messaging.OutboxKafkaSender;
import ec.gob.sumak.works.adapter.WorksTelemetry;
import ec.gob.sumak.works.application.port.EventPublicationException;
import ec.gob.sumak.works.application.port.EventPublisher;
import ec.gob.sumak.works.application.port.OutboxMessage;
import java.util.Map;
import java.util.Set;
import org.apache.kafka.clients.producer.Producer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends the stored payload to the topic of its event type: {@code WorkPublished} as in {@code
 * contracts/events/works-v1.asyncapi.yaml}, and {@code PaymentVoucherRegistered} of the funds saga.
 */
public final class KafkaEventPublisher implements EventPublisher, AutoCloseable {
  static final String TOPIC = "sumak.works.work-published.v1";
  static final String VOUCHER_TOPIC = "sumak.works.payment-voucher-registered.v1";
  private static final Logger LOG = LoggerFactory.getLogger(KafkaEventPublisher.class);

  private final Producer<String, String> producer;
  private final Map<String, OutboxKafkaSender<OutboxMessage>> senders;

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
    var tracing = new KafkaTracing(telemetry::start, telemetry::mdc, telemetry::inject);
    this.senders =
        Map.of(
            PostgresOutboxStore.EVENT_TYPE, sender(tracing, TOPIC, PostgresOutboxStore.EVENT_TYPE),
            PostgresVoucherOutbox.EVENT_TYPE,
                sender(tracing, VOUCHER_TOPIC, PostgresVoucherOutbox.EVENT_TYPE));
  }

  private static OutboxKafkaSender<OutboxMessage> sender(
      KafkaTracing tracing, String topic, String eventType) {
    return new OutboxKafkaSender<>(
        LOG,
        tracing,
        topic,
        Set.of(eventType),
        cause -> new EventPublicationException("event was not acknowledged", cause));
  }

  @Override
  public void publish(OutboxMessage message) {
    var sender = senders.get(message.eventType());
    if (sender == null) {
      throw new EventPublicationException(
          "no topic for this event type", new IllegalStateException(message.eventType()));
    }
    sender.publish(producer, message);
  }

  @Override
  public void close() {
    senders.get(PostgresOutboxStore.EVENT_TYPE).close(producer);
  }
}
