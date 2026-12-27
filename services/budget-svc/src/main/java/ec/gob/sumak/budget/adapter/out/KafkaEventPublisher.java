package ec.gob.sumak.budget.adapter.out;

import ec.gob.sumak.budget.adapter.BudgetTelemetry;
import ec.gob.sumak.budget.application.port.EventPublicationException;
import ec.gob.sumak.budget.application.port.EventPublisher;
import ec.gob.sumak.budget.application.port.OutboxMessage;
import ec.gob.sumak.messaging.KafkaTracing;
import ec.gob.sumak.messaging.TopicRoutedPublisher;
import java.util.Map;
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

  private final TopicRoutedPublisher<OutboxMessage> routed;

  public KafkaEventPublisher(String bootstrapServers, BudgetTelemetry telemetry) {
    var tracing = new KafkaTracing(telemetry::start, telemetry::mdc, telemetry::inject);
    this.routed =
        new TopicRoutedPublisher<>(
            LOG,
            bootstrapServers,
            tracing,
            Map.of(
                PostgresOutboxStore.EVENT_TYPE, TOPIC,
                PostgresFundsOutbox.RESERVED, FUNDS_RESERVED_TOPIC,
                PostgresFundsOutbox.REJECTED, FUNDS_REJECTED_TOPIC),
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
