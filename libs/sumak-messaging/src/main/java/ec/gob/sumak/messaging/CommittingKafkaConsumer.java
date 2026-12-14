package ec.gob.sumak.messaging;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRebalanceListener;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.WakeupException;
import org.slf4j.Logger;
import org.springframework.context.SmartLifecycle;

/**
 * Poll loop with manual commit. Auto-commit is off: the offset of a record is committed
 * synchronously only after the processor reports that its database transaction committed (or that
 * it was quarantined). A record that cannot proceed pauses its partition, seeks back to it and is
 * tried again after the pause; later records of that partition are never skipped.
 */
public class CommittingKafkaConsumer implements SmartLifecycle {
  private static final Duration POLL_TIMEOUT = Duration.ofMillis(500);
  private static final Duration SHUTDOWN_WAIT = Duration.ofSeconds(10);

  private final Consumer<String, byte[]> consumer;
  private final Settings settings;
  private final Predicate<ConsumerRecord<String, byte[]>> mustPause;
  private final Map<TopicPartition, Instant> pausedUntil = new HashMap<>();
  private volatile boolean running;
  private Thread thread;

  /**
   * @param log logger of the owning consumer
   * @param startMessage logged when the loop starts, without record data
   */
  public record Settings(
      Logger log,
      List<String> topics,
      Duration pauseDuration,
      Clock clock,
      String threadName,
      String startMessage) {
    public Settings {
      topics = List.copyOf(topics);
    }
  }

  /**
   * @param mustPause processes one record and returns true when its offset must not be committed
   */
  protected CommittingKafkaConsumer(
      Consumer<String, byte[]> consumer,
      Predicate<ConsumerRecord<String, byte[]>> mustPause,
      Settings settings) {
    this.consumer = consumer;
    this.mustPause = mustPause;
    this.settings = settings;
  }

  /** One iteration of the loop; tests drive it without a thread. */
  public final void pollOnce(Duration timeout) {
    resumeDue();
    var records = consumer.poll(timeout);
    for (TopicPartition partition : records.partitions()) {
      for (var record : records.records(partition)) {
        if (mustPause.test(record)) {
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
      settings
          .log()
          .atDebug()
          .addKeyValue("operation", "offset_commit")
          .log("Offset committed partition={} next_offset={}", partition.partition(), nextOffset);
      return true;
    } catch (KafkaException failure) {
      // The inbox makes the redelivery harmless: the duplicate has no second effect.
      settings
          .log()
          .atError()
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
    pausedUntil.put(partition, settings.clock().instant().plus(settings.pauseDuration()));
    settings
        .log()
        .atWarn()
        .addKeyValue("operation", "partition_pause")
        .log(
            "Partition {} paused for {} ms at offset {}",
            partition.partition(),
            settings.pauseDuration().toMillis(),
            offset);
  }

  private void resumeDue() {
    var now = settings.clock().instant();
    var iterator = pausedUntil.entrySet().iterator();
    while (iterator.hasNext()) {
      var entry = iterator.next();
      if (!now.isBefore(entry.getValue())) {
        consumer.resume(List.of(entry.getKey()));
        iterator.remove();
        settings
            .log()
            .atInfo()
            .addKeyValue("operation", "partition_pause")
            .log("Partition {} resumed", entry.getKey().partition());
      }
    }
  }

  private void run() {
    Logger log = settings.log();
    log.atInfo().addKeyValue("operation", "consumer_loop").log(settings.startMessage());
    consumer.subscribe(
        settings.topics(),
        new ConsumerRebalanceListener() {
          @Override
          public void onPartitionsRevoked(Collection<TopicPartition> partitions) {
            pausedUntil.keySet().removeAll(partitions);
          }

          @Override
          public void onPartitionsAssigned(Collection<TopicPartition> partitions) {
            log.atInfo()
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
          log.atError()
              .addKeyValue("operation", "consumer_loop")
              .addKeyValue("error_code", "POLL_FAILED")
              .log("Poll iteration failed: {}", failure.getClass().getSimpleName());
          backOff();
        }
      }
    } finally {
      consumer.close();
      log.atInfo().addKeyValue("operation", "consumer_loop").log("Consumer stopped");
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
    thread = new Thread(this::run, settings.threadName());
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
