package ec.gob.sumak.notification.adapter.in.kafka;

import ec.gob.sumak.notification.adapter.in.kafka.DomainEventRecordProcessor.Decision;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRebalanceListener;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.WakeupException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Poll loop of the domain-event consumer. Auto-commit is off: the offset of a record is committed
 * synchronously only after the processor reports that its database transaction committed (or that
 * it was quarantined). A record that cannot proceed pauses its partition, seeks back to it and is
 * tried again after {@code pauseDuration}; later records of that partition are never skipped.
 */
public final class DomainEventConsumer implements SmartLifecycle {
  private static final Logger LOG = LoggerFactory.getLogger(DomainEventConsumer.class);
  private static final Duration POLL_TIMEOUT = Duration.ofMillis(500);
  private static final Duration SHUTDOWN_WAIT = Duration.ofSeconds(10);

  private final Consumer<String, byte[]> consumer;
  private final DomainEventRecordProcessor processor;
  private final List<String> topics;
  private final Duration pauseDuration;
  private final Clock clock;
  private final Map<TopicPartition, Instant> pausedUntil = new HashMap<>();
  private volatile boolean running;
  private Thread thread;

  DomainEventConsumer(
      Consumer<String, byte[]> consumer,
      DomainEventRecordProcessor processor,
      List<String> topics,
      Duration pauseDuration,
      Clock clock) {
    this.consumer = consumer;
    this.processor = processor;
    this.topics = topics;
    this.pauseDuration = pauseDuration;
    this.clock = clock;
  }

  /** One iteration of the loop; package-private so tests drive it without a thread. */
  void pollOnce(Duration timeout) {
    resumeDue();
    var records = consumer.poll(timeout);
    for (TopicPartition partition : records.partitions()) {
      for (var record : records.records(partition)) {
        Decision decision = processor.process(record);
        if (decision == Decision.PAUSE_PARTITION) {
          pause(partition, record.offset());
          break;
        }
        if (!commit(partition, record.offset() + 1)) {
          // Not committed: re-read the rest of the batch instead of skipping it.
          consumer.seek(partition, record.offset() + 1);
          break;
        }
      }
    }
  }

  private boolean commit(TopicPartition partition, long nextOffset) {
    try {
      consumer.commitSync(Map.of(partition, new OffsetAndMetadata(nextOffset)));
      LOG.atDebug()
          .addKeyValue("operation", "offset_commit")
          .log("Offset committed partition={} next_offset={}", partition.partition(), nextOffset);
      return true;
    } catch (KafkaException failure) {
      // The inbox makes the redelivery harmless: the duplicate has no second effect.
      LOG.atError()
          .addKeyValue("operation", "offset_commit")
          .addKeyValue("error_code", "OFFSET_COMMIT_FAILED")
          .log(
              "Offset commit failed partition={} ({}); the record may be redelivered",
              partition.partition(),
              failure.getClass().getSimpleName());
      return false;
    }
  }

  private void pause(TopicPartition partition, long offset) {
    consumer.pause(List.of(partition));
    consumer.seek(partition, offset);
    pausedUntil.put(partition, clock.instant().plus(pauseDuration));
    LOG.atWarn()
        .addKeyValue("operation", "partition_pause")
        .log(
            "Partition {} paused for {} ms at offset {}",
            partition.partition(),
            pauseDuration.toMillis(),
            offset);
  }

  private void resumeDue() {
    var now = clock.instant();
    var iterator = pausedUntil.entrySet().iterator();
    while (iterator.hasNext()) {
      var entry = iterator.next();
      if (!now.isBefore(entry.getValue())) {
        consumer.resume(List.of(entry.getKey()));
        iterator.remove();
        LOG.atInfo()
            .addKeyValue("operation", "partition_pause")
            .log("Partition {} resumed", entry.getKey().partition());
      }
    }
  }

  private void run() {
    LOG.atInfo()
        .addKeyValue("operation", "consumer_loop")
        .log("Consumer started topics={}", topics.size());
    consumer.subscribe(
        topics,
        new ConsumerRebalanceListener() {
          @Override
          public void onPartitionsRevoked(Collection<TopicPartition> partitions) {
            pausedUntil.keySet().removeAll(partitions);
          }

          @Override
          public void onPartitionsAssigned(Collection<TopicPartition> partitions) {
            LOG.atInfo()
                .addKeyValue("operation", "consumer_loop")
                .log("Assigned {} partition(s)", partitions.size());
          }
        });
    try {
      while (running) {
        try {
          pollOnce(POLL_TIMEOUT);
        } catch (WakeupException wakeup) {
          if (!running) {
            break;
          }
        } catch (RuntimeException failure) {
          LOG.atError()
              .addKeyValue("operation", "consumer_loop")
              .addKeyValue("error_code", "POLL_FAILED")
              .log("Poll iteration failed: {}", failure.getClass().getSimpleName());
          backOff();
        }
      }
    } finally {
      consumer.close();
      LOG.atInfo().addKeyValue("operation", "consumer_loop").log("Consumer stopped");
    }
  }

  private void backOff() {
    try {
      Thread.sleep(1000);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      running = false;
    }
  }

  @Override
  public void start() {
    running = true;
    thread = new Thread(this::run, "notification-event-consumer");
    thread.start();
  }

  @Override
  public void stop() {
    running = false;
    consumer.wakeup();
    try {
      thread.join(SHUTDOWN_WAIT.toMillis());
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
    }
  }

  @Override
  public boolean isRunning() {
    return running;
  }
}
