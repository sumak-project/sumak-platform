package ec.gob.sumak.config.adapter.out;

import ec.gob.sumak.config.adapter.ConfigTelemetry;
import ec.gob.sumak.config.application.NotificationWebhookService;
import ec.gob.sumak.config.application.port.NotificationGateway;
import ec.gob.sumak.logging.CorrelationId;
import ec.gob.sumak.observability.SumakObservability;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import io.opentelemetry.api.trace.SpanKind;
import java.time.Clock;
import java.time.Duration;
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
  NotificationGateway notificationGateway(
      @Value("${sumak.config.notify.webhook.url:}") String url,
      @Value("${sumak.config.notify.webhook.credential:}") String credential,
      @Value("${sumak.config.notify.webhook.hmac-key:}") String hmacKey,
      @Value("${sumak.config.notify.webhook.trusted-certificate-file:}") String trustedCertificate,
      @Value("${sumak.config.notify.webhook.resilience.timeout:PT12S}") Duration timeout,
      @Value("${sumak.config.notify.webhook.resilience.failure-threshold:5}") int failureThreshold,
      @Value("${sumak.config.notify.webhook.resilience.open-duration:PT30S}") Duration openDuration,
      ConfigTelemetry telemetry,
      SumakObservability observability) {
    // Decorator: timeout and circuit breaker, never a retry of the POST (SCRUM-355, ADR-0003).
    return new ResilientNotificationGateway(
        SignedWebhookGateway.secure(url, credential, hmacKey, trustedCertificate, telemetry),
        new ResilienceSettings(timeout, 1, Duration.ofMillis(100), failureThreshold, openDuration),
        ResilienceTelemetry.of(observability));
  }

  @Bean
  NotificationWebhookService notificationWebhookService(
      DataSource dataSource, NotificationGateway gateway) {
    return new NotificationWebhookService(
        new PostgresNotificationDeliveryStore(dataSource),
        gateway,
        Clock.systemUTC(),
        Thread::sleep,
        () -> ThreadLocalRandom.current().nextDouble());
  }

  @Bean(initMethod = "start")
  NotificationWebhookSchedule notificationWebhookSchedule(
      NotificationWebhookService service, ConfigTelemetry telemetry) {
    return new NotificationWebhookSchedule(service, telemetry);
  }

  /** Runs on its own thread, so retries never delay the Kafka relay. */
  static final class NotificationWebhookSchedule implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(NotificationWebhookSchedule.class);

    private final NotificationWebhookService service;
    private final ConfigTelemetry telemetry;
    private final ScheduledExecutorService executor =
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("notify-webhook").daemon().factory());

    NotificationWebhookSchedule(NotificationWebhookService service, ConfigTelemetry telemetry) {
      this.service = service;
      this.telemetry = telemetry;
    }

    void start() {
      LOG.atInfo().addKeyValue("operation", "notify_webhook").log("notification sender started");
      executor.scheduleWithFixedDelay(this::run, 1, 1, TimeUnit.SECONDS);
    }

    void run() {
      // Each pass is a unit of work of its own, so it gets its own correlation id. The service
      // logs the outcome of every delivery.
      try (var scope = CorrelationId.open(null)) {
        var span = telemetry.start("notify_webhook_pass", SpanKind.INTERNAL, null);
        try (var current = span.makeCurrent();
            var mdc = telemetry.mdc(span)) {
          service.deliverNext();
        } catch (RuntimeException failure) {
          ConfigTelemetry.fail(span, failure);
          throw failure;
        } finally {
          span.end();
        }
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
