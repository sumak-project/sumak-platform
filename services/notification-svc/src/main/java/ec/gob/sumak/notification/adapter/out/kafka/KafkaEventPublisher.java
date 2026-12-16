package ec.gob.sumak.notification.adapter.out.kafka;

import ec.gob.sumak.messaging.KafkaTracing;
import ec.gob.sumak.messaging.OutboxKafkaSender;
import ec.gob.sumak.notification.adapter.NotificationTelemetry;
import ec.gob.sumak.notification.application.NotificationEventRecorder;
import ec.gob.sumak.notification.application.port.EventPublicationException;
import ec.gob.sumak.notification.application.port.EventPublisher;
import ec.gob.sumak.notification.application.port.OutboxMessage;
import java.util.Set;
import org.apache.kafka.clients.producer.Producer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends the stored envelope to the configured topic ({@code NOTIFICATION_OUTBOX_TOPIC}; the name is
 * deployment configuration, never a code default), keyed by the recipient reference. Synchronous
 * send: it returns only after the broker acknowledged (acks=all, idempotent producer). The W3C
 * {@code traceparent} travels as a record header, never in the payload. Request and delivery
 * timeouts bound every attempt; retry is the relay's persisted backoff.
 */
public final class KafkaEventPublisher implements EventPublisher, AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(KafkaEventPublisher.class);
  private static final Set<String> EVENT_TYPES =
      Set.of(NotificationEventRecorder.CREATED_EVENT, NotificationEventRecorder.READ_EVENT);

  private final Producer<String, String> producer;
  private final OutboxKafkaSender<OutboxMessage> sender;

  public KafkaEventPublisher(
      String bootstrapServers, NotificationTelemetry telemetry, String topic) {
    if (bootstrapServers == null || bootstrapServers.isBlank()) {
      LOG.atError()
          .addKeyValue("operation", "kafka_start")
          .addKeyValue("error_code", "OUTBOX_BOOTSTRAP_MISSING")
          .log("outbox relay is enabled without Kafka bootstrap servers");
      throw new IllegalArgumentException("Kafka bootstrap servers are required by the relay");
    }
    if (topic == null || topic.isBlank()) {
      LOG.atError()
          .addKeyValue("operation", "kafka_start")
          .addKeyValue("error_code", "OUTBOX_TOPIC_MISSING")
          .log("outbox relay is enabled without a topic");
      throw new IllegalArgumentException("the outbox topic is required by the relay");
    }
    String target = topic.strip();
    LOG.atInfo()
        .addKeyValue("operation", "kafka_start")
        .log("Kafka producer configured for topic {}", target);
    this.producer = OutboxKafkaSender.producer(bootstrapServers);
    this.sender =
        new OutboxKafkaSender<>(
            LOG,
            new KafkaTracing(telemetry::start, telemetry::mdc, telemetry::inject),
            target,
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
