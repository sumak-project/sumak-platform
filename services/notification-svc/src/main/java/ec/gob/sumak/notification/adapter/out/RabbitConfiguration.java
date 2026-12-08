package ec.gob.sumak.notification.adapter.out;

import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import ec.gob.sumak.notification.adapter.in.rabbit.DeliveryTaskConsumer;
import ec.gob.sumak.notification.application.FcmDeliveryService;
import ec.gob.sumak.notification.application.TelegramDeliveryService;
import java.io.IOException;
import java.util.Optional;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * RabbitMQ work queue for deliveries (SCRUM-224). Active only with a configured host; otherwise the
 * service keeps the in-process executors. Credentials come from the environment, never logged.
 */
@Configuration(proxyBeanMethods = false)
@Profile("!migration")
@ConditionalOnExpression("!'${sumak.notification.rabbit.host:}'.isBlank()")
class RabbitConfiguration {
  private static final Logger LOG = LoggerFactory.getLogger(RabbitConfiguration.class);

  @Bean(destroyMethod = "close")
  Connection notificationRabbitConnection(
      @Value("${sumak.notification.rabbit.host}") String host,
      @Value("${sumak.notification.rabbit.port:5672}") int port,
      @Value("${sumak.notification.rabbit.virtual-host:}") String vhost,
      @Value("${sumak.notification.rabbit.username:}") String username,
      @Value("${sumak.notification.rabbit.password:}") String password)
      throws IOException, TimeoutException {
    if (vhost.isBlank()) {
      throw new IllegalStateException(
          "NOTIFICATION_RABBIT_VHOST is required with RabbitMQ enabled");
    }
    var factory = new ConnectionFactory();
    factory.setHost(host);
    factory.setPort(port);
    factory.setVirtualHost(vhost);
    if (!username.isBlank()) {
      factory.setUsername(username);
      factory.setPassword(password);
    }
    factory.setAutomaticRecoveryEnabled(true);
    factory.setConnectionTimeout(5_000);
    factory.setClientProperties(java.util.Map.of("connection_name", "notification-svc"));
    LOG.atInfo()
        .addKeyValue("operation", "rabbit_connect")
        .log("Connecting to RabbitMQ host={} port={} vhost={}", host, port, vhost);
    return factory.newConnection("notification-svc");
  }

  @Bean(destroyMethod = "close")
  RabbitDeliveryPublisher rabbitDeliveryPublisher(
      Connection notificationRabbitConnection,
      @Value("${sumak.notification.rabbit.retry-delay-ms:30000}") long retryDelayMs) {
    return new RabbitDeliveryPublisher(notificationRabbitConnection, retryDelayMs);
  }

  @Bean(destroyMethod = "close")
  @ConditionalOnExpression("'${sumak.notification.rabbit.consumer-enabled:true}' == 'true'")
  DeliveryTaskConsumer deliveryTaskConsumer(
      Connection notificationRabbitConnection,
      TelegramDeliveryService telegram,
      Optional<FcmDeliveryService> fcm,
      @Value("${sumak.notification.rabbit.retry-delay-ms:30000}") long retryDelayMs) {
    return new DeliveryTaskConsumer(
        notificationRabbitConnection,
        retryDelayMs,
        telegram::deliver,
        id ->
            fcm.ifPresentOrElse(
                service -> service.deliver(id),
                () ->
                    LOG.atWarn()
                        .addKeyValue("operation", "rabbit_delivery_task")
                        .addKeyValue("error_code", "FCM_DISABLED")
                        .log("FCM task ignored: no FCM credential delivery_id={}", id)));
  }
}
