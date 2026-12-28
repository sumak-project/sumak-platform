package ec.gob.sumak.media.adapter.out;

import ec.gob.sumak.media.adapter.MediaTelemetry;
import ec.gob.sumak.media.application.port.EventPublicationException;
import ec.gob.sumak.media.application.port.EventPublisher;
import ec.gob.sumak.media.application.port.MediaEvent;
import ec.gob.sumak.media.application.port.OutboxMessage;
import ec.gob.sumak.messaging.KafkaTracing;
import ec.gob.sumak.messaging.TopicRoutedPublisher;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends each stored payload to the topic of its event type: {@code sumak.media.<kebab-event>.v1},
 * for example {@code sumak.media.media-uploaded.v1}.
 */
public final class KafkaEventPublisher implements EventPublisher, AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(KafkaEventPublisher.class);

  private final TopicRoutedPublisher<OutboxMessage> routed;

  public KafkaEventPublisher(String bootstrapServers, MediaTelemetry telemetry) {
    var tracing = new KafkaTracing(telemetry::start, telemetry::mdc, telemetry::inject);
    var topics =
        Arrays.stream(MediaEvent.Type.values())
            .collect(Collectors.toMap(MediaEvent.Type::wireName, KafkaEventPublisher::topicFor));
    this.routed =
        new TopicRoutedPublisher<>(
            LOG, bootstrapServers, tracing, Map.copyOf(topics), EventPublicationException::new);
  }

  static String topicFor(MediaEvent.Type type) {
    return "sumak.media."
        + type.wireName()
            .replaceAll("([a-z0-9])([A-Z])", "$1-$2")
            .toLowerCase(java.util.Locale.ROOT)
        + ".v1";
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
