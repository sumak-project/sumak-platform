package ec.gob.sumak.notification.adapter.in.rabbit;

import static org.assertj.core.api.Assertions.assertThat;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import ec.gob.sumak.notification.adapter.RabbitDeliveryTopology;
import ec.gob.sumak.notification.adapter.out.RabbitDeliveryPublisher;
import ec.gob.sumak.notification.application.port.DeliveryDispatcher.Channel;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.RabbitMQContainer;

/** Real RabbitMQ: publish, consume, retry through the TTL queue and dead-letter. */
class DeliveryTaskConsumerIT {
  private static final long RETRY_MS = 200;
  private static RabbitMQContainer rabbit;
  private static Connection connection;
  private com.rabbitmq.client.Channel admin;
  private RabbitDeliveryPublisher publisher;
  private DeliveryTaskConsumer consumer;

  @BeforeAll
  static void start() throws Exception {
    rabbit = new RabbitMQContainer("rabbitmq:4.1.4-management-alpine");
    rabbit.start();
    var factory = new ConnectionFactory();
    factory.setHost(rabbit.getHost());
    factory.setPort(rabbit.getAmqpPort());
    connection = factory.newConnection("notification-it");
  }

  @AfterAll
  static void stop() throws Exception {
    connection.close();
    rabbit.stop();
  }

  @BeforeEach
  void declare() throws Exception {
    admin = connection.createChannel();
    publisher = new RabbitDeliveryPublisher(connection, RETRY_MS);
    for (String queue :
        List.of(
            RabbitDeliveryTopology.QUEUE,
            RabbitDeliveryTopology.RETRY_QUEUE,
            RabbitDeliveryTopology.DLQ)) {
      admin.queuePurge(queue);
    }
  }

  @AfterEach
  void close() throws Exception {
    if (consumer != null) {
      consumer.close();
    }
    publisher.close();
    admin.close();
  }

  private interface Check {
    boolean ok() throws Exception;
  }

  private static void awaitTrue(int seconds, Check check) throws Exception {
    long deadline = System.nanoTime() + seconds * 1_000_000_000L;
    while (!check.ok()) {
      if (System.nanoTime() > deadline) {
        throw new AssertionError("condition not met in " + seconds + "s");
      }
      Thread.sleep(50);
    }
  }

  @Test
  void publishedTaskIsConsumedByTheMatchingChannelHandler() throws Exception {
    var telegram = new CopyOnWriteArrayList<UUID>();
    var fcm = new CopyOnWriteArrayList<UUID>();
    consumer = new DeliveryTaskConsumer(connection, RETRY_MS, telegram::add, fcm::add);
    var telegramId = UUID.randomUUID();
    var fcmId = UUID.randomUUID();
    publisher.publish(Channel.TELEGRAM, telegramId);
    publisher.publish(Channel.FCM, fcmId);
    awaitTrue(10, () -> !telegram.isEmpty() && !fcm.isEmpty());
    assertThat(telegram).containsExactly(telegramId);
    assertThat(fcm).containsExactly(fcmId);
  }

  @Test
  void aHandlerThatKeepsFailingEndsInTheDlqAfterThreeAttempts() throws Exception {
    var calls = new AtomicInteger();
    consumer =
        new DeliveryTaskConsumer(
            connection,
            RETRY_MS,
            id -> {
              calls.incrementAndGet();
              throw new IllegalStateException("synthetic failure");
            },
            id -> {});
    publisher.publish(Channel.TELEGRAM, UUID.randomUUID());
    awaitTrue(15, () -> admin.messageCount(RabbitDeliveryTopology.DLQ) == 1);
    assertThat(calls.get()).isEqualTo(RabbitDeliveryTopology.MAX_ATTEMPTS);
    assertThat(admin.messageCount(RabbitDeliveryTopology.QUEUE)).isZero();
    assertThat(admin.messageCount(RabbitDeliveryTopology.RETRY_QUEUE)).isZero();
  }

  @Test
  void aMalformedBodyGoesStraightToTheDlq() throws Exception {
    var calls = new AtomicInteger();
    consumer =
        new DeliveryTaskConsumer(
            connection, RETRY_MS, id -> calls.incrementAndGet(), id -> calls.incrementAndGet());
    var properties =
        new AMQP.BasicProperties.Builder()
            .deliveryMode(2)
            .headers(java.util.Map.of(RabbitDeliveryTopology.HEADER_CHANNEL, "TELEGRAM"))
            .build();
    admin.basicPublish(
        RabbitDeliveryTopology.EXCHANGE,
        RabbitDeliveryTopology.ROUTING_KEY,
        properties,
        "not-a-uuid".getBytes(StandardCharsets.UTF_8));
    awaitTrue(10, () -> admin.messageCount(RabbitDeliveryTopology.DLQ) == 1);
    assertThat(calls.get()).isZero();
  }
}
