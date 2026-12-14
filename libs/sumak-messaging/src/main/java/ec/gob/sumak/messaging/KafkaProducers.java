package ec.gob.sumak.messaging;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;

/** Idempotent, acks=all string producers with hard time bounds. */
public final class KafkaProducers {
  private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(2);

  private KafkaProducers() {}

  /** {@code extra} adds settings such as {@code linger.ms}. */
  public static Producer<String, String> acknowledged(
      String bootstrapServers, Duration deliveryTimeout, Map<String, Object> extra) {
    var settings = new HashMap<String, Object>(extra);
    settings.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
    settings.put(ProducerConfig.ACKS_CONFIG, "all");
    settings.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
    settings.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, (int) REQUEST_TIMEOUT.toMillis());
    settings.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, (int) REQUEST_TIMEOUT.toMillis());
    settings.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, (int) deliveryTimeout.toMillis());
    return new KafkaProducer<>(settings, new StringSerializer(), new StringSerializer());
  }
}
