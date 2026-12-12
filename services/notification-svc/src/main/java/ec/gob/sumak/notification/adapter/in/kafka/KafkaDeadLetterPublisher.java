package ec.gob.sumak.notification.adapter.in.kafka;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/** Idempotent, acks=all producer for the dead-letter topic with a hard delivery bound. */
final class KafkaDeadLetterPublisher implements DeadLetterPublisher, AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(KafkaDeadLetterPublisher.class);
  private static final Duration DELIVERY_TIMEOUT = Duration.ofSeconds(5);
  private static final JsonMapper MAPPER = JsonMapper.builder().build();

  private final Producer<String, String> producer;
  private final String topic;
  private final Clock clock;

  KafkaDeadLetterPublisher(String bootstrapServers, String topic, Clock clock) {
    this(
        new KafkaProducer<>(
            Map.<String, Object>of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,
                bootstrapServers,
                ProducerConfig.ACKS_CONFIG,
                "all",
                ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG,
                true,
                ProducerConfig.MAX_BLOCK_MS_CONFIG,
                2000,
                ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG,
                2000,
                ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG,
                (int) DELIVERY_TIMEOUT.toMillis()),
            new StringSerializer(),
            new StringSerializer()),
        topic,
        clock);
  }

  KafkaDeadLetterPublisher(Producer<String, String> producer, String topic, Clock clock) {
    this.producer = producer;
    this.topic = topic;
    this.clock = clock;
  }

  @Override
  public void publish(DeadLetter deadLetter) throws DeadLetterException {
    var body = MAPPER.createObjectNode();
    body.put("eventId", deadLetter.eventId());
    body.put("errorCode", deadLetter.errorCode());
    body.put("digest", deadLetter.digest());
    body.put("consumer", "notification-svc");
    body.put("sourceTopic", deadLetter.sourceTopic());
    body.put("sourcePartition", deadLetter.sourcePartition());
    body.put("sourceOffset", deadLetter.sourceOffset());
    body.put("failedAt", clock.instant().toString());
    var record =
        new ProducerRecord<>(
            topic,
            deadLetter.sourcePartition() + "-" + deadLetter.sourceOffset(),
            MAPPER.writeValueAsString(body));
    record.headers().add("error_code", deadLetter.errorCode().getBytes(StandardCharsets.UTF_8));
    try {
      producer.send(record).get(DELIVERY_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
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
    producer.close(DELIVERY_TIMEOUT);
  }
}
