package ec.gob.sumak.incident.adapter.out;

import ec.gob.sumak.incident.adapter.IncidentTelemetry;
import ec.gob.sumak.incident.application.port.EventPublicationException;
import ec.gob.sumak.incident.application.port.EventPublisher;
import ec.gob.sumak.incident.application.port.OutboxMessage;
import ec.gob.sumak.messaging.KafkaTracing;
import ec.gob.sumak.messaging.OutboxKafkaSender;
import java.util.Set;
import org.apache.kafka.clients.producer.Producer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Each fact has its own topic; IncidentReported goes to the restricted one. */
final class KafkaEventPublisher implements EventPublisher, AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(KafkaEventPublisher.class);

  private final Producer<String, String> producer;
  private final OutboxKafkaSender<OutboxMessage> reported;
  private final OutboxKafkaSender<OutboxMessage> statusChanged;

  KafkaEventPublisher(
      Producer<String, String> producer,
      IncidentTelemetry telemetry,
      String reportedTopic,
      String statusChangedTopic) {
    if (reportedTopic.isBlank() || statusChangedTopic.isBlank()) {
      throw new IllegalArgumentException("both outbox topics are required by the relay");
    }
    this.producer = producer;
    var tracing = new KafkaTracing(telemetry::start, telemetry::mdc, telemetry::inject);
    this.reported = sender(tracing, reportedTopic, OutboxRow.REPORTED);
    this.statusChanged = sender(tracing, statusChangedTopic, OutboxRow.STATUS_CHANGED);
    LOG.atInfo().addKeyValue("operation", "kafka_start").log("Kafka producer configured");
  }

  private static OutboxKafkaSender<OutboxMessage> sender(
      KafkaTracing tracing, String topic, String type) {
    return new OutboxKafkaSender<>(
        LOG,
        tracing,
        topic.strip(),
        Set.of(type),
        cause -> new EventPublicationException("event was not acknowledged", cause));
  }

  @Override
  public void publish(OutboxMessage message) {
    (OutboxRow.REPORTED.equals(message.eventType()) ? reported : statusChanged)
        .publish(producer, message);
  }

  @Override
  public void close() {
    reported.close(producer);
  }
}
