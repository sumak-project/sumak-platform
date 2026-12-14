package ec.gob.sumak.messaging;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.KafkaException;
import org.slf4j.Logger;
import tools.jackson.databind.json.JsonMapper;

/** Producer for the dead-letter topic of one consumer, with a hard delivery bound. */
public final class KafkaDeadLetterSender implements AutoCloseable {
  private static final Duration DELIVERY_TIMEOUT = Duration.ofSeconds(5);
  private static final JsonMapper MAPPER = JsonMapper.builder().build();

  private final Producer<String, String> producer;
  private final Origin origin;

  /** Where the dead letters come from and go to. */
  public record Origin(Logger log, String consumer, String topic, Clock clock) {}

  /** The quarantine was not confirmed: the record must stay uncommitted. */
  public static final class UnconfirmedException extends Exception {
    private static final long serialVersionUID = 1L;

    UnconfirmedException(Throwable cause) {
      super("dead-letter publication was not acknowledged", cause);
    }
  }

  public KafkaDeadLetterSender(Producer<String, String> producer, Origin origin) {
    this.producer = producer;
    this.origin = origin;
  }

  public static KafkaDeadLetterSender connect(String bootstrapServers, Origin origin) {
    return new KafkaDeadLetterSender(
        KafkaProducers.acknowledged(bootstrapServers, DELIVERY_TIMEOUT, Map.of()), origin);
  }

  public void send(QuarantinedRecord letter) throws UnconfirmedException {
    var body = MAPPER.createObjectNode();
    body.put("eventId", letter.eventId());
    body.put("errorCode", letter.errorCode());
    body.put("digest", letter.digest());
    body.put("consumer", origin.consumer());
    body.put("sourceTopic", letter.sourceTopic());
    body.put("sourcePartition", letter.sourcePartition());
    body.put("sourceOffset", letter.sourceOffset());
    body.put("failedAt", origin.clock().instant().toString());
    var record =
        new ProducerRecord<>(
            origin.topic(),
            letter.sourcePartition() + "-" + letter.sourceOffset(),
            MAPPER.writeValueAsString(body));
    record.headers().add("error_code", letter.errorCode().getBytes(StandardCharsets.UTF_8));
    try {
      producer.send(record).get(DELIVERY_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
      origin
          .log()
          .atDebug()
          .addKeyValue("operation", "dead_letter_publish")
          .log("Dead letter acknowledged topic={}", origin.topic());
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new UnconfirmedException(interrupted);
    } catch (ExecutionException | TimeoutException | KafkaException failure) {
      throw new UnconfirmedException(failure);
    }
  }

  @Override
  public void close() {
    producer.close(DELIVERY_TIMEOUT);
  }
}
