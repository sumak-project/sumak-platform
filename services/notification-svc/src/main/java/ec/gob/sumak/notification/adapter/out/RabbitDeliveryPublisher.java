package ec.gob.sumak.notification.adapter.out;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Connection;
import ec.gob.sumak.notification.adapter.RabbitDeliveryTopology;
import ec.gob.sumak.notification.application.port.DeliveryDispatcher;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Publishes delivery tasks with publisher confirms. A failure surfaces as an exception: the row
 * stays PENDING and the sweeper recovers it, so a broker outage loses no delivery. Logs carry the
 * channel kind and the delivery id only.
 */
public final class RabbitDeliveryPublisher implements DeliveryDispatcher, AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(RabbitDeliveryPublisher.class);
  private static final long CONFIRM_TIMEOUT_MILLIS = 5_000L;

  private final com.rabbitmq.client.Channel amqp;

  public RabbitDeliveryPublisher(Connection connection, long retryDelayMillis) {
    try {
      this.amqp = connection.createChannel();
      RabbitDeliveryTopology.declare(amqp, retryDelayMillis);
      amqp.confirmSelect();
    } catch (IOException failure) {
      throw new IllegalStateException("RabbitMQ topology declaration failed", failure);
    }
    LOG.atInfo().addKeyValue("operation", "rabbit_publisher_start").log("Delivery publisher ready");
  }

  @Override
  public synchronized void publish(Channel kind, UUID deliveryId) {
    var properties =
        new AMQP.BasicProperties.Builder()
            .deliveryMode(2)
            .contentType("text/plain")
            .messageId(deliveryId.toString())
            .headers(
                Map.of(
                    RabbitDeliveryTopology.HEADER_CHANNEL,
                    kind.name(),
                    RabbitDeliveryTopology.HEADER_ATTEMPT,
                    1))
            .build();
    try {
      amqp.basicPublish(
          RabbitDeliveryTopology.EXCHANGE,
          RabbitDeliveryTopology.ROUTING_KEY,
          true,
          properties,
          deliveryId.toString().getBytes(StandardCharsets.UTF_8));
      amqp.waitForConfirmsOrDie(CONFIRM_TIMEOUT_MILLIS);
      LOG.atDebug()
          .addKeyValue("operation", "rabbit_publish")
          .log("Delivery task published channel={} delivery_id={}", kind, deliveryId);
    } catch (IOException | TimeoutException failure) {
      throw new IllegalStateException("Delivery task not confirmed by the broker", failure);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(
          "Interrupted while publishing the delivery task", interrupted);
    }
  }

  @Override
  public void close() {
    try {
      amqp.close();
    } catch (IOException | TimeoutException | RuntimeException failure) {
      LOG.atDebug().log("RabbitMQ publisher channel close failed: {}", failure.getClass());
    }
  }
}
