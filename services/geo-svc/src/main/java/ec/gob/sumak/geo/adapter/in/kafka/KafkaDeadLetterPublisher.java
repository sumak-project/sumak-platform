package ec.gob.sumak.geo.adapter.in.kafka;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.KafkaException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Copies the record unchanged, without its headers (no trace context), plus the error code. */
final class KafkaDeadLetterPublisher implements DeadLetterPublisher, AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(KafkaDeadLetterPublisher.class);
  private static final Duration TIMEOUT = Duration.ofSeconds(5);

  private final Producer<String, byte[]> producer;
  private final String topic;

  KafkaDeadLetterPublisher(Producer<String, byte[]> producer, String topic) {
    this.producer = producer;
    this.topic = topic;
  }

  @Override
  public void publish(ConsumerRecord<String, byte[]> record, String errorCode)
      throws DeadLetterException {
    var copy = new ProducerRecord<>(topic, record.key(), record.value());
    copy.headers().add("error_code", errorCode.getBytes(StandardCharsets.UTF_8));
    try {
      producer.send(copy).get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
      LOG.atDebug()
          .addKeyValue("operation", "dead_letter_publish")
          .log("Dead letter acknowledged topic={}", topic);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new DeadLetterException(interrupted);
    } catch (ExecutionException | TimeoutException | KafkaException failure) {
      throw new DeadLetterException(failure);
    }
  }

  @Override
  public void close() {
    producer.close(TIMEOUT);
    LOG.atInfo().addKeyValue("operation", "kafka_close").log("Dead-letter producer closed");
  }
}
