package ec.gob.sumak.works.adapter.out;

import ec.gob.sumak.messaging.KafkaTracing;
import ec.gob.sumak.messaging.TopicRoutedPublisher;
import ec.gob.sumak.works.adapter.WorksTelemetry;
import ec.gob.sumak.works.application.port.EventPublicationException;
import ec.gob.sumak.works.application.port.EventPublisher;
import ec.gob.sumak.works.application.port.OutboxMessage;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends the stored payload to the topic of its event type: {@code WorkPublished} as in {@code
 * contracts/events/works-v1.asyncapi.yaml}, and {@code PaymentVoucherRegistered} of the funds saga.
 */
public final class KafkaEventPublisher implements EventPublisher, AutoCloseable {
  static final String TOPIC = "sumak.works.work-published.v1";
  static final String CHANGED_TOPIC = "sumak.works.work-changed.v1";
  static final String VOUCHER_TOPIC = "sumak.works.payment-voucher-registered.v1";
  private static final Logger LOG = LoggerFactory.getLogger(KafkaEventPublisher.class);

  private final TopicRoutedPublisher<OutboxMessage> routed;

  public KafkaEventPublisher(String bootstrapServers, WorksTelemetry telemetry) {
    var tracing = new KafkaTracing(telemetry::start, telemetry::mdc, telemetry::inject);
    this.routed =
        new TopicRoutedPublisher<>(
            LOG,
            bootstrapServers,
            tracing,
            Map.of(
                PostgresOutboxStore.EVENT_TYPE, TOPIC,
                PostgresOutboxStore.CHANGED_EVENT_TYPE, CHANGED_TOPIC,
                PostgresVoucherOutbox.EVENT_TYPE, VOUCHER_TOPIC),
            EventPublicationException::new);
  }

  @Override
  public void publish(OutboxMessage message) {
    routed.publish(message);
  }

  @Override
  public void close() {
    routed.close();
  }
}
