package ec.gob.sumak.notification.adapter.in.rabbit;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.Delivery;
import ec.gob.sumak.notification.adapter.RabbitDeliveryTopology;
import ec.gob.sumak.notification.application.port.DeliveryDispatcher.Channel;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Worker of the delivery queue (notification-dispatch-worker, same deployable). Manual ack after
 * the handler returned. A handler that throws is retried through the TTL retry queue up to {@link
 * RabbitDeliveryTopology#MAX_ATTEMPTS} attempts, then the task goes to the DLQ. A malformed task
 * goes straight to the DLQ. The delivery services already own the row state machine, so a handled
 * failure inside them never reaches this class.
 */
public final class DeliveryTaskConsumer implements AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(DeliveryTaskConsumer.class);
  private static final String OPERATION = "rabbit_delivery_task";

  private final com.rabbitmq.client.Channel amqp;
  private final Consumer<UUID> telegram;
  private final Consumer<UUID> fcm;

  public DeliveryTaskConsumer(
      Connection connection, long retryDelayMillis, Consumer<UUID> telegram, Consumer<UUID> fcm) {
    this.telegram = telegram;
    this.fcm = fcm;
    try {
      this.amqp = connection.createChannel();
      RabbitDeliveryTopology.declare(amqp, retryDelayMillis);
      amqp.basicQos(1);
      amqp.basicConsume(
          RabbitDeliveryTopology.QUEUE,
          false,
          (tag, delivery) -> handle(delivery),
          tag -> LOG.atWarn().addKeyValue("operation", OPERATION).log("Consumer cancelled"));
    } catch (IOException failure) {
      throw new IllegalStateException("RabbitMQ consumer start failed", failure);
    }
    LOG.atInfo().addKeyValue("operation", "rabbit_consumer_start").log("Delivery worker ready");
  }

  private void handle(Delivery delivery) throws IOException {
    long tag = delivery.getEnvelope().getDeliveryTag();
    var headers = delivery.getProperties().getHeaders();
    int attempt = 1;
    Channel kind = null;
    UUID deliveryId = null;
    try {
      deliveryId = UUID.fromString(new String(delivery.getBody(), StandardCharsets.UTF_8).trim());
      kind = Channel.valueOf(String.valueOf(headers.get(RabbitDeliveryTopology.HEADER_CHANNEL)));
      Object raw = headers.get(RabbitDeliveryTopology.HEADER_ATTEMPT);
      if (raw instanceof Number number) {
        attempt = number.intValue();
      }
    } catch (RuntimeException malformed) {
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "TASK_MALFORMED")
          .log("Malformed delivery task sent to the DLQ");
      forward(RabbitDeliveryTopology.DLQ, delivery, attempt);
      amqp.basicAck(tag, false);
      return;
    }
    try {
      (kind == Channel.FCM ? fcm : telegram).accept(deliveryId);
      LOG.atInfo()
          .addKeyValue("operation", OPERATION)
          .log("Delivery task handled channel={} delivery_id={}", kind, deliveryId);
    } catch (RuntimeException failure) {
      if (attempt >= RabbitDeliveryTopology.MAX_ATTEMPTS) {
        LOG.atError()
            .addKeyValue("operation", OPERATION)
            .addKeyValue("error_code", "TASK_EXHAUSTED")
            .log(
                "Delivery task out of attempts, sent to the DLQ delivery_id={} cause={}",
                deliveryId,
                failure.getClass().getSimpleName());
        forward(RabbitDeliveryTopology.DLQ, delivery, attempt);
      } else {
        LOG.atWarn()
            .addKeyValue("operation", OPERATION)
            .addKeyValue("error_code", "TASK_RETRY")
            .log(
                "Delivery task failed, retry {} delivery_id={} cause={}",
                attempt + 1,
                deliveryId,
                failure.getClass().getSimpleName());
        forward(RabbitDeliveryTopology.RETRY_QUEUE, delivery, attempt + 1);
      }
    }
    amqp.basicAck(tag, false);
  }

  /** Republishes through the default exchange straight to a queue, then the caller acks. */
  private void forward(String queue, Delivery delivery, int attempt) throws IOException {
    var original = delivery.getProperties().getHeaders();
    var headers = original == null ? new HashMap<String, Object>() : new HashMap<>(original);
    headers.put(RabbitDeliveryTopology.HEADER_ATTEMPT, attempt);
    var properties =
        new AMQP.BasicProperties.Builder()
            .deliveryMode(2)
            .contentType("text/plain")
            .messageId(delivery.getProperties().getMessageId())
            .headers(headers)
            .build();
    amqp.basicPublish("", queue, properties, delivery.getBody());
  }

  @Override
  public void close() {
    try {
      amqp.close();
    } catch (IOException | TimeoutException | RuntimeException failure) {
      LOG.atDebug().log("RabbitMQ consumer channel close failed: {}", failure.getClass());
    }
  }
}
