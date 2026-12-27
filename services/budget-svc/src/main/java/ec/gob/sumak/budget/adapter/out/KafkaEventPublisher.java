package ec.gob.sumak.budget.adapter.out;

import ec.gob.sumak.budget.adapter.BudgetTelemetry;
import ec.gob.sumak.budget.application.port.EventPublicationException;
import ec.gob.sumak.budget.application.port.EventPublisher;
import ec.gob.sumak.budget.application.port.OutboxMessage;
import ec.gob.sumak.messaging.KafkaTracing;
import ec.gob.sumak.messaging.OutboxKafkaSender;
import java.util.Map;
import java.util.Set;
import org.apache.kafka.clients.producer.Producer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends the stored payload to the topic of its event type: {@code BudgetPublished} as in {@code
 * contracts/events/budget-v1.asyncapi.yaml}, and the funds outcome of the reservation saga.
 */
public final class KafkaEventPublisher implements EventPublisher, AutoCloseable {
  static final String TOPIC = "sumak.budget.budget-published.v1";
  static final String FUNDS_RESERVED_TOPIC = "sumak.budget.funds-reserved.v1";
  static final String FUNDS_REJECTED_TOPIC = "sumak.budget.funds-rejected.v1";
  private static final Logger LOG = LoggerFactory.getLogger(KafkaEventPublisher.class);

  private final Producer<String, String> producer;
  private final Map<String, OutboxKafkaSender<OutboxMessage>> senders;

  public KafkaEventPublisher(String bootstrapServers, BudgetTelemetry telemetry) {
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
            PostgresFundsOutbox.RESERVED,
                sender(tracing, FUNDS_RESERVED_TOPIC, PostgresFundsOutbox.RESERVED),
            PostgresFundsOutbox.REJECTED,
                sender(tracing, FUNDS_REJECTED_TOPIC, PostgresFundsOutbox.REJECTED));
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
