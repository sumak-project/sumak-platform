package ec.gob.sumak.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.logging.CorrelationId;
import io.opentelemetry.api.OpenTelemetry;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class OutboxKafkaSenderTest {
  private static final class NotAcknowledged extends RuntimeException {
    private static final long serialVersionUID = 1L;

    NotAcknowledged(Throwable cause) {
      super(cause);
    }
  }

  private static KafkaTracing tracing() {
    var tracer = OpenTelemetry.noop().getTracer("test");
    return new KafkaTracing(
        (name, kind, carrier) -> tracer.spanBuilder(name).setSpanKind(kind).startSpan(),
        span -> ec.gob.sumak.observability.TraceMdc.open(null),
        header -> header.accept("traceparent", "synthetic"));
  }

  private final OutboxKafkaSender<TestEvent> sender =
      new OutboxKafkaSender<>(
          LoggerFactory.getLogger(OutboxKafkaSenderTest.class),
          tracing(),
          "synthetic.topic",
          Set.of("Changed"),
          NotAcknowledged::new);

  private static MockProducer<String, String> producer(boolean autoComplete) {
    return new MockProducer<>(autoComplete, null, new StringSerializer(), new StringSerializer());
  }

  @Test
  void sendsThePayloadKeyedWithTraceAndCorrelationHeaders() {
    var producer = producer(true);
    var message = TestEvent.of("Changed", 0);

    try (var scope = CorrelationId.open("corr-test-12345678")) {
      sender.publish(producer, message);
    }

    var sent = producer.history().getFirst();
    assertThat(sent.topic()).isEqualTo("synthetic.topic");
    assertThat(sent.key()).isEqualTo(message.key().toString());
    assertThat(sent.value()).isEqualTo(message.payload());
    assertThat(sent.headers().lastHeader("traceparent")).isNotNull();
    assertThat(
            new String(
                sent.headers().lastHeader(CorrelationId.HEADER).value(), StandardCharsets.UTF_8))
        .isEqualTo("corr-test-12345678");
    sender.close(producer);
    assertThat(producer.closed()).isTrue();
  }

  @Test
  void anUnknownEventTypeIsNotSent() {
    var producer = producer(true);
    var message = TestEvent.of("Other", 0);

    assertThatThrownBy(() -> sender.publish(producer, message)).isInstanceOf(NotAcknowledged.class);
    assertThat(producer.history()).isEmpty();
  }

  @Test
  void anUnacknowledgedSendBecomesThePublicationFailure() {
    var producer = producer(true);
    producer.sendException = new org.apache.kafka.common.errors.TimeoutException("synthetic");
    var message = TestEvent.of("Changed", 1);

    assertThatThrownBy(() -> sender.publish(producer, message)).isInstanceOf(NotAcknowledged.class);
  }

  @Test
  void anInterruptionKeepsTheInterruptFlag() {
    var producer = producer(false);
    var message = TestEvent.of("Changed", 0);
    Thread.currentThread().interrupt();

    assertThatThrownBy(() -> sender.publish(producer, message)).isInstanceOf(NotAcknowledged.class);
    assertThat(Thread.interrupted()).isTrue();
  }

  @Test
  void theRelayProducerIsBuiltWithoutABroker() {
    try (var producer = OutboxKafkaSender.producer("127.0.0.1:1")) {
      assertThat(producer).isNotNull();
    }
  }
}
