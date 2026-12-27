package ec.gob.sumak.messaging;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.opentelemetry.api.OpenTelemetry;
import java.util.Map;
import java.util.function.BiFunction;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class TopicRoutedPublisherTest {
  private static final class PublicationFailure extends RuntimeException {
    private static final long serialVersionUID = 1L;

    PublicationFailure(String message, Throwable cause) {
      super(message, cause);
    }
  }

  private static final BiFunction<String, Exception, RuntimeException> FAILURE =
      PublicationFailure::new;

  private static KafkaTracing tracing() {
    var tracer = OpenTelemetry.noop().getTracer("test");
    return new KafkaTracing(
        (name, kind, carrier) -> tracer.spanBuilder(name).setSpanKind(kind).startSpan(),
        span -> ec.gob.sumak.observability.TraceMdc.open(null),
        header -> header.accept("traceparent", "synthetic"));
  }

  private static TopicRoutedPublisher<TestEvent> publisher(
      String bootstrap, Map<String, String> topics) {
    return new TopicRoutedPublisher<>(
        LoggerFactory.getLogger(TopicRoutedPublisherTest.class),
        bootstrap,
        tracing(),
        topics,
        FAILURE);
  }

  @Test
  void refusesToStartWithoutBootstrapServers() {
    assertThatThrownBy(() -> publisher(" ", Map.of("Changed", "synthetic.topic")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> publisher(null, Map.of("Changed", "synthetic.topic")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void refusesAnEmptyRoutingTable() {
    assertThatThrownBy(() -> publisher("localhost:9092", Map.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void rejectsAnEventTypeWithoutTopic() {
    try (var routed = publisher("localhost:9092", Map.of("Changed", "synthetic.topic"))) {
      assertThatThrownBy(() -> routed.publish(TestEvent.of("Unknown", 0)))
          .isInstanceOf(PublicationFailure.class)
          .hasMessage("no topic for this event type");
    }
  }
}
