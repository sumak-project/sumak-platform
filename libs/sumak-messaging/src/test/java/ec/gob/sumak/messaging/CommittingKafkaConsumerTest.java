package ec.gob.sumak.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.MockConsumer;
import org.apache.kafka.clients.consumer.internals.AutoOffsetResetStrategy;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class CommittingKafkaConsumerTest {
  private static final TopicPartition PARTITION = new TopicPartition("topic", 0);

  private static final class MutableClock extends Clock {
    private final AtomicReference<Instant> now =
        new AtomicReference<>(Instant.parse("2026-01-01T00:00:00Z"));

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now.get();
    }
  }

  private final MockConsumer<String, byte[]> kafka =
      new MockConsumer<>(AutoOffsetResetStrategy.EARLIEST.name());
  private final MutableClock clock = new MutableClock();
  private final AtomicBoolean pause = new AtomicBoolean();

  private CommittingKafkaConsumer consumer() {
    return new CommittingKafkaConsumer(
        kafka,
        record -> pause.get(),
        new CommittingKafkaConsumer.Settings(
            LoggerFactory.getLogger(CommittingKafkaConsumerTest.class),
            List.of("topic"),
            Duration.ofSeconds(5),
            clock,
            "test-consumer",
            "Consumer started"));
  }

  private void assignWithOneRecord() {
    kafka.assign(List.of(PARTITION));
    kafka.updateBeginningOffsets(Map.of(PARTITION, 0L));
    kafka.addRecord(
        new ConsumerRecord<>("topic", 0, 0, "key", "v".getBytes(StandardCharsets.UTF_8)));
  }

  @Test
  void commitsAProcessedRecord() {
    assignWithOneRecord();

    consumer().pollOnce(Duration.ZERO);

    assertThat(kafka.committed(Set.of(PARTITION)).get(PARTITION).offset()).isEqualTo(1);
  }

  @Test
  void pausesWithoutCommitAndResumesAfterThePause() {
    assignWithOneRecord();
    pause.set(true);
    var consumer = consumer();

    consumer.pollOnce(Duration.ZERO);
    assertThat(kafka.paused()).containsExactly(PARTITION);
    assertThat(kafka.position(PARTITION)).isZero();
    assertThat(kafka.committed(Set.of(PARTITION))).doesNotContainKey(PARTITION);

    clock.now.set(clock.instant().plusSeconds(5));
    consumer.pollOnce(Duration.ZERO);
    assertThat(kafka.paused()).isEmpty();
  }

  @Test
  void aFailedCommitSeeksSoNothingIsSkipped() {
    var failing =
        new MockConsumer<String, byte[]>(AutoOffsetResetStrategy.EARLIEST.name()) {
          @Override
          public synchronized void commitSync(
              Map<TopicPartition, org.apache.kafka.clients.consumer.OffsetAndMetadata> offsets) {
            throw new KafkaException("synthetic");
          }
        };
    failing.assign(List.of(PARTITION));
    failing.updateBeginningOffsets(Map.of(PARTITION, 0L));
    failing.addRecord(new ConsumerRecord<>("topic", 0, 0, "key", new byte[0]));
    var consumer =
        new CommittingKafkaConsumer(
            failing,
            record -> false,
            new CommittingKafkaConsumer.Settings(
                LoggerFactory.getLogger(CommittingKafkaConsumerTest.class),
                List.of("topic"),
                Duration.ofSeconds(5),
                clock,
                "test-consumer",
                "Consumer started"));

    consumer.pollOnce(Duration.ZERO);

    assertThat(failing.position(PARTITION)).isEqualTo(1);
  }

  @Test
  void startsItsThreadAndStopsIt() throws Exception {
    var consumer = consumer();
    var polling = new CountDownLatch(1);
    kafka.schedulePollTask(polling::countDown);

    consumer.start();
    assertThat(consumer.isRunning()).isTrue();
    assertThat(polling.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(kafka.subscription()).containsExactly("topic");
    consumer.stop();

    assertThat(consumer.isRunning()).isFalse();
    assertThat(kafka.closed()).isTrue();
  }
}
