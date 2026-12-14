package ec.gob.sumak.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class KafkaDeadLetterSenderTest {
  private record Letter(
      String eventId,
      String errorCode,
      String digest,
      String sourceTopic,
      int sourcePartition,
      long sourceOffset)
      implements QuarantinedRecord {}

  private static final Letter LETTER =
      new Letter("unknown", "EVENT_MALFORMED", "abc", "source", 2, 7);

  private static KafkaDeadLetterSender.Origin origin() {
    return new KafkaDeadLetterSender.Origin(
        LoggerFactory.getLogger(KafkaDeadLetterSenderTest.class),
        "synthetic-svc",
        "dead",
        Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC));
  }

  private static MockProducer<String, String> producer(boolean autoComplete) {
    return new MockProducer<>(autoComplete, null, new StringSerializer(), new StringSerializer());
  }

  @Test
  void sendsOnlyIdsCodeAndDigest() throws Exception {
    var producer = producer(true);
    try (var sender = new KafkaDeadLetterSender(producer, origin())) {
      sender.send(LETTER);
    }

    var sent = producer.history().getFirst();
    assertThat(sent.topic()).isEqualTo("dead");
    assertThat(sent.key()).isEqualTo("2-7");
    assertThat(sent.value())
        .contains("\"consumer\":\"synthetic-svc\"", "\"errorCode\":\"EVENT_MALFORMED\"")
        .contains("\"failedAt\":\"2026-01-01T00:00:00Z\"", "\"sourceOffset\":7");
    assertThat(sent.headers().lastHeader("error_code")).isNotNull();
    assertThat(producer.closed()).isTrue();
  }

  @Test
  void anUnconfirmedSendIsReported() {
    var producer = producer(true);
    producer.sendException = new org.apache.kafka.common.errors.TimeoutException("synthetic");
    var sender = new KafkaDeadLetterSender(producer, origin());

    assertThatThrownBy(() -> sender.send(LETTER))
        .isInstanceOf(KafkaDeadLetterSender.UnconfirmedException.class);
  }

  @Test
  void anInterruptionKeepsTheInterruptFlag() {
    var sender = new KafkaDeadLetterSender(producer(false), origin());
    Thread.currentThread().interrupt();

    assertThatThrownBy(() -> sender.send(LETTER))
        .isInstanceOf(KafkaDeadLetterSender.UnconfirmedException.class);
    assertThat(Thread.interrupted()).isTrue();
  }

  @Test
  void connectsLazily() {
    try (var sender = KafkaDeadLetterSender.connect("127.0.0.1:1", origin())) {
      assertThat(sender).isNotNull();
    }
  }
}
