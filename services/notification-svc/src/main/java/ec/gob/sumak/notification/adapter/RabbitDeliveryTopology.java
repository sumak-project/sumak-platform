package ec.gob.sumak.notification.adapter;

import com.rabbitmq.client.Channel;
import java.io.IOException;
import java.util.Map;

/**
 * Durable RabbitMQ topology of the delivery work queue (contract: notification.deliver.v1). Main
 * queue; a TTL retry queue that dead-letters back to the main exchange; a DLQ for tasks that are
 * out of attempts. Declaration is idempotent.
 */
public final class RabbitDeliveryTopology {
  public static final String EXCHANGE = "notification.deliver.v1";
  public static final String ROUTING_KEY = "notification.deliver";
  public static final String QUEUE = "notification.deliver.v1";
  public static final String RETRY_QUEUE = "notification.deliver.retry.v1";
  public static final String DLQ = "notification.deliver.dlq.v1";
  public static final String HEADER_CHANNEL = "channel";
  public static final String HEADER_ATTEMPT = "attempt";
  public static final int MAX_ATTEMPTS = 3;

  private RabbitDeliveryTopology() {}

  public static void declare(Channel channel, long retryDelayMillis) throws IOException {
    channel.exchangeDeclare(EXCHANGE, "direct", true);
    channel.queueDeclare(QUEUE, true, false, false, null);
    channel.queueBind(QUEUE, EXCHANGE, ROUTING_KEY);
    channel.queueDeclare(
        RETRY_QUEUE,
        true,
        false,
        false,
        Map.of(
            "x-message-ttl", retryDelayMillis,
            "x-dead-letter-exchange", EXCHANGE,
            "x-dead-letter-routing-key", ROUTING_KEY));
    channel.queueDeclare(DLQ, true, false, false, null);
  }
}
