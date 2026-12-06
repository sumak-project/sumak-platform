package ec.gob.sumak.config.adapter.out;

import ec.gob.sumak.config.application.NotificationWebhookService;
import ec.gob.sumak.logging.CorrelationId;
import java.time.Clock;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Off unless explicitly enabled. When enabled, incomplete settings stop the startup. */
@Configuration(proxyBeanMethods = false)
@Profile("!migration")
@ConditionalOnProperty(name = "sumak.config.notify.webhook.enabled", havingValue = "true")
class NotificationWebhookConfiguration {
  @Bean
  SignedWebhookGateway signedWebhookGateway(
      @Value("${sumak.config.notify.webhook.url:}") String url,
      @Value("${sumak.config.notify.webhook.credential:}") String credential,
      @Value("${sumak.config.notify.webhook.hmac-key:}") String hmacKey) {
    return SignedWebhookGateway.secure(url, credential, hmacKey);
  }

  @Bean
  NotificationWebhookService notificationWebhookService(
      DataSource dataSource, SignedWebhookGateway gateway) {
    return new NotificationWebhookService(
        new PostgresNotificationDeliveryStore(dataSource),
        gateway,
        Clock.systemUTC(),
        Thread::sleep,
        () -> ThreadLocalRandom.current().nextDouble());
  }

  @Bean(initMethod = "start")
  NotificationWebhookSchedule notificationWebhookSchedule(NotificationWebhookService service) {
    return new NotificationWebhookSchedule(service);
  }

  /** Runs on its own thread, so retries never delay the Kafka relay. */
  static final class NotificationWebhookSchedule implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(NotificationWebhookSchedule.class);

    private final NotificationWebhookService service;
    private final ScheduledExecutorService executor =
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("notify-webhook").daemon().factory());

    NotificationWebhookSchedule(NotificationWebhookService service) {
      this.service = service;
    }

    void start() {
      LOG.atInfo().addKeyValue("operation", "notify_webhook").log("notification sender started");
      executor.scheduleWithFixedDelay(this::run, 1, 1, TimeUnit.SECONDS);
    }

    void run() {
      // Each pass is a unit of work of its own, so it gets its own correlation id. The service
      // logs the outcome of every delivery.
      try (var scope = CorrelationId.open(null)) {
        service.deliverNext();
      } catch (RuntimeException failure) {
        // A thrown task would cancel the schedule.
        LOG.atError()
            .addKeyValue("operation", "notify_webhook")
            .addKeyValue("error_code", "DELIVERY_PASS_FAILED")
            .log("notification delivery pass failed: {}", failure.getClass().getSimpleName());
      }
    }

    @Override
    public void close() {
      executor.shutdownNow();
    }
  }
}
