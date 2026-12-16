package ec.gob.sumak.notification.adapter.out.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.logging.CorrelationId;
import ec.gob.sumak.notification.adapter.TestTelemetry;
import ec.gob.sumak.notification.application.NotificationEventRecorder;
import ec.gob.sumak.notification.application.port.OutboxMessage;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;

/** The record carries the current correlation id as a header and the payload is never touched. */
class KafkaCorrelationHeaderTest {
  private static final String PAYLOAD = "{\"synthetic\":true}";

  @Test
  void publishCarriesTheCurrentCorrelationIdAsAHeaderAndLeavesThePayloadUntouched()
      throws Exception {
    try (var fixture = new TestTelemetry()) {
      var mock = newMock();
      var publisher = publisherWith(mock, fixture);

      try (var scope = CorrelationId.open("corr-test-12345678")) {
        publisher.publish(message());
      }

      var sent = mock.history().getFirst();
      var header = sent.headers().lastHeader("x-correlation-id");
      assertThat(header).isNotNull();
      assertThat(new String(header.value(), StandardCharsets.UTF_8))
          .isEqualTo("corr-test-12345678");
      assertThat(sent.value()).isEqualTo(PAYLOAD);
    }
  }

  @Test
  void publishAddsNoCorrelationHeaderWhenNoneIsOpen() throws Exception {
    try (var fixture = new TestTelemetry()) {
      var mock = newMock();
      var publisher = publisherWith(mock, fixture);

      publisher.publish(message());

      var sent = mock.history().getFirst();
      assertThat(sent.headers().lastHeader("x-correlation-id")).isNull();
      assertThat(sent.value()).isEqualTo(PAYLOAD);
    }
  }

  private static MockProducer<String, String> newMock() {
    return new MockProducer<>(true, null, new StringSerializer(), new StringSerializer());
  }

  private static OutboxMessage message() {
    return new OutboxMessage(
        UUID.randomUUID(),
        UUID.randomUUID(),
        NotificationEventRecorder.CREATED_EVENT,
        PAYLOAD,
        0,
        Instant.parse("2026-01-01T00:00:00Z"));
  }

  /** The production constructor builds a real (unconnected) producer; swap in the mock. */
  private static KafkaEventPublisher publisherWith(
      MockProducer<String, String> mock, TestTelemetry fixture) throws Exception {
    var publisher =
        new KafkaEventPublisher("127.0.0.1:1", fixture.telemetry, "synthetic.notification.topic");
    Field field = KafkaEventPublisher.class.getDeclaredField("producer");
    field.setAccessible(true);
    try (var real = (KafkaProducer<?, ?>) field.get(publisher)) {
      field.set(publisher, mock);
    }
    return publisher;
  }
}
