package ec.gob.sumak.notification.adapter.out;

import ec.gob.sumak.notification.adapter.NotificationTelemetry;
import ec.gob.sumak.notification.application.DeviceDestinationService;
import ec.gob.sumak.notification.application.EventNotificationMapper;
import ec.gob.sumak.notification.application.FcmDeliveryService;
import ec.gob.sumak.notification.application.ProcessDomainEventService;
import ec.gob.sumak.notification.application.RequestNotificationService;
import ec.gob.sumak.notification.application.TelegramDeliveryService;
import ec.gob.sumak.notification.application.TelegramDestinationService;
import ec.gob.sumak.notification.application.TelegramLinkService;
import ec.gob.sumak.notification.application.port.IdempotencyStore;
import ec.gob.sumak.notification.application.port.InboxStore;
import ec.gob.sumak.notification.application.port.NotificationStoreException;
import ec.gob.sumak.notification.application.port.StaleNotificationException;
import ec.gob.sumak.notification.application.port.TelegramDispatcher;
import ec.gob.sumak.notification.application.port.UnitOfWork;
import ec.gob.sumak.observability.SumakObservability;
import ec.gob.sumak.resilience.CircuitBreakerConfig;
import ec.gob.sumak.resilience.Idempotency;
import ec.gob.sumak.resilience.OperationTimeoutException;
import ec.gob.sumak.resilience.Policy;
import ec.gob.sumak.resilience.ResiliencePipeline;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import ec.gob.sumak.resilience.RetryConfig;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Wires the event slice: stores, the Telegram destination use cases and, when the n8n webhook is
 * configured, the signed gateway with its own sender thread and sweeper. The send runs after the
 * commit on a separate bounded executor so Telegram can neither fail the in-app notification nor
 * stall the Kafka consumer. Without a webhook URL no Telegram delivery row is created.
 */
@Configuration(proxyBeanMethods = false)
@Profile("!migration")
class EventProcessingConfiguration {
  private static final Logger LOG = LoggerFactory.getLogger(EventProcessingConfiguration.class);

  /** Store failures and timeouts are transient; a wrong event never is. */
  static boolean isTransient(Throwable failure) {
    return failure instanceof NotificationStoreException
        || failure instanceof OperationTimeoutException
        || failure instanceof StaleNotificationException;
  }

  @Bean
  PostgresEventStore postgresEventStore(JdbcTemplate jdbc) {
    return new PostgresEventStore(jdbc);
  }

  @Bean
  EventNotificationMapper eventNotificationMapper() {
    return new EventNotificationMapper();
  }

  @Bean
  PostgresDeviceStore postgresDeviceStore(JdbcTemplate jdbc) {
    return new PostgresDeviceStore(jdbc);
  }

  @Bean
  DeviceDestinationService deviceDestinationService(
      UnitOfWork unitOfWork,
      PostgresDeviceStore devices,
      IdempotencyStore idempotency,
      SumakObservability observability,
      @Value("${sumak.notification.write.timeout:PT3S}") Duration timeout,
      @Value("${sumak.notification.write.retry-attempts:3}") int attempts,
      @Value("${sumak.notification.write.breaker-failure-threshold:5}") int failureThreshold,
      @Value("${sumak.notification.write.breaker-open-duration:PT30S}") Duration openDuration) {
    return new DeviceDestinationService(
        unitOfWork,
        devices,
        idempotency,
        pipeline(
            "notification-device",
            observability,
            timeout,
            attempts,
            failureThreshold,
            openDuration));
  }

  /** FCM sender; without a service account file no push is sent (the bean does not exist). */
  @Bean(destroyMethod = "close")
  @ConditionalOnExpression("!'${sumak.notification.fcm.credential-file:}'.isBlank()")
  FcmHttpV1Gateway fcmHttpV1Gateway(
      NotificationTelemetry telemetry,
      @Value("${sumak.notification.fcm.credential-file:}") String credentialFile) {
    return FcmHttpV1Gateway.fromCredentialFile(credentialFile, telemetry);
  }

  @Bean
  PostgresFcmDeliveryStore postgresFcmDeliveryStore(JdbcTemplate jdbc) {
    return new PostgresFcmDeliveryStore(jdbc);
  }

  /** Exists only with an FCM credential; without it no FCM delivery row is created. */
  @Bean
  @ConditionalOnExpression("!'${sumak.notification.fcm.credential-file:}'.isBlank()")
  FcmDeliveryService fcmDeliveryService(
      PostgresFcmDeliveryStore deliveries,
      PostgresDeviceStore devices,
      InboxStore templates,
      FcmHttpV1Gateway gateway) {
    return new FcmDeliveryService(deliveries, devices, templates, gateway, Clock.systemUTC());
  }

  @Bean(destroyMethod = "shutdown")
  ThreadPoolExecutor fcmSenderExecutor() {
    return new ThreadPoolExecutor(
        1,
        2,
        30L,
        TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(1000),
        Thread.ofPlatform().name("fcm-sender").daemon().factory(),
        (task, pool) ->
            // The row stays PENDING; the sweeper sends it later.
            LOG.atWarn()
                .addKeyValue("operation", "fcm_dispatch")
                .addKeyValue("error_code", "QUEUE_FULL")
                .log("FCM sender queue is full; the sweeper will pick the delivery up"));
  }

  @Bean(destroyMethod = "shutdownNow")
  ScheduledExecutorService fcmSweeper(
      java.util.Optional<FcmDeliveryService> delivery,
      @Value("${sumak.notification.fcm.sweep-interval:PT30S}") Duration interval) {
    var scheduler =
        new ScheduledThreadPoolExecutor(
            1, Thread.ofPlatform().name("fcm-sweeper").daemon().factory());
    delivery.ifPresent(
        service ->
            scheduler.scheduleWithFixedDelay(
                () -> {
                  try {
                    service.sweepPending(interval, 50);
                  } catch (RuntimeException failure) {
                    LOG.atError()
                        .addKeyValue("operation", "fcm_sweep")
                        .addKeyValue("error_code", "SWEEP_FAILED")
                        .log("FCM sweep failed: {}", failure.getClass().getSimpleName());
                  }
                },
                interval.toMillis(),
                interval.toMillis(),
                TimeUnit.MILLISECONDS));
    return scheduler;
  }

  @Bean
  TelegramDestinationService telegramDestinationService(
      UnitOfWork unitOfWork,
      PostgresEventStore events,
      IdempotencyStore idempotency,
      SumakObservability observability,
      @Value("${sumak.notification.write.timeout:PT3S}") Duration timeout,
      @Value("${sumak.notification.write.retry-attempts:3}") int attempts,
      @Value("${sumak.notification.write.breaker-failure-threshold:5}") int failureThreshold,
      @Value("${sumak.notification.write.breaker-open-duration:PT30S}") Duration openDuration) {
    return new TelegramDestinationService(
        unitOfWork,
        events,
        idempotency,
        pipeline(
            "notification-destination",
            observability,
            timeout,
            attempts,
            failureThreshold,
            openDuration));
  }

  @Bean(destroyMethod = "close")
  @ConditionalOnExpression("!'${sumak.notification.telegram.webhook.url:}'.isBlank()")
  SignedTelegramWebhookGateway signedTelegramWebhookGateway(
      NotificationTelemetry telemetry,
      @Value("${sumak.notification.telegram.webhook.url:}") String url,
      @Value("${sumak.notification.telegram.webhook.credential:}") String credential,
      @Value("${sumak.notification.telegram.webhook.hmac-key:}") String hmacKey,
      @Value("${sumak.notification.telegram.webhook.trusted-certificate-file:}")
          String trustedCertificate) {
    return SignedTelegramWebhookGateway.secure(
        url, credential, hmacKey, trustedCertificate, telemetry);
  }

  /** The welcome goes through the same signed webhook; without it a link still completes. */
  @Bean
  TelegramLinkService telegramLinkService(
      UnitOfWork unitOfWork,
      PostgresEventStore events,
      java.util.Optional<SignedTelegramWebhookGateway> gateway,
      ThreadPoolExecutor telegramSenderExecutor,
      SumakObservability observability,
      @Value("${sumak.notification.telegram.bot-username:}") String botUsername,
      @Value("${sumak.notification.write.timeout:PT3S}") Duration timeout,
      @Value("${sumak.notification.write.retry-attempts:3}") int attempts,
      @Value("${sumak.notification.write.breaker-failure-threshold:5}") int failureThreshold,
      @Value("${sumak.notification.write.breaker-open-duration:PT30S}") Duration openDuration) {
    TelegramDispatcher dispatcher =
        gateway
            .map(TelegramDispatcher.class::cast)
            .orElseGet(EventProcessingConfiguration::disabled);
    return new TelegramLinkService(
        unitOfWork,
        events,
        events,
        dispatcher,
        telegramSenderExecutor,
        pipeline(
            "notification-telegram-link",
            observability,
            timeout,
            attempts,
            failureThreshold,
            openDuration),
        Clock.systemUTC(),
        botUsername);
  }

  @Bean
  TelegramDeliveryService telegramDeliveryService(
      PostgresEventStore events, java.util.Optional<SignedTelegramWebhookGateway> gateway) {
    TelegramDispatcher dispatcher =
        gateway
            .map(TelegramDispatcher.class::cast)
            .orElseGet(EventProcessingConfiguration::disabled);
    return new TelegramDeliveryService(events, events, dispatcher, Clock.systemUTC());
  }

  /** Never reached: with no webhook no delivery row exists. Refuses without sending. */
  private static TelegramDispatcher disabled() {
    return message -> new TelegramDispatcher.Attempt(TelegramDispatcher.Outcome.FAILED, "DISABLED");
  }

  @Bean(destroyMethod = "shutdown")
  ThreadPoolExecutor telegramSenderExecutor() {
    var executor =
        new ThreadPoolExecutor(
            1,
            1,
            0L,
            TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(1000),
            Thread.ofPlatform().name("telegram-sender").daemon().factory(),
            (task, pool) ->
                // The row stays PENDING; the sweeper sends it later.
                LOG.atWarn()
                    .addKeyValue("operation", "telegram_dispatch")
                    .addKeyValue("error_code", "QUEUE_FULL")
                    .log("Telegram sender queue is full; the sweeper will pick the delivery up"));
    return executor;
  }

  @Bean(destroyMethod = "shutdownNow")
  ScheduledExecutorService telegramSweeper(
      TelegramDeliveryService delivery,
      java.util.Optional<SignedTelegramWebhookGateway> gateway,
      @Value("${sumak.notification.telegram.sweep-interval:PT30S}") Duration interval) {
    var scheduler =
        new ScheduledThreadPoolExecutor(
            1, Thread.ofPlatform().name("telegram-sweeper").daemon().factory());
    if (gateway.isPresent()) {
      scheduler.scheduleWithFixedDelay(
          () -> {
            try {
              delivery.sweepPending(interval, 50);
            } catch (RuntimeException failure) {
              LOG.atError()
                  .addKeyValue("operation", "telegram_sweep")
                  .addKeyValue("error_code", "SWEEP_FAILED")
                  .log("Telegram sweep failed: {}", failure.getClass().getSimpleName());
            }
          },
          interval.toMillis(),
          interval.toMillis(),
          TimeUnit.MILLISECONDS);
    }
    return scheduler;
  }

  @Bean
  ProcessDomainEventService processDomainEventService(
      UnitOfWork unitOfWork,
      EventNotificationMapper mapper,
      RequestNotificationService requests,
      PostgresEventStore events,
      TelegramDeliveryService delivery,
      java.util.Optional<SignedTelegramWebhookGateway> gateway,
      ThreadPoolExecutor telegramSenderExecutor,
      java.util.Optional<FcmDeliveryService> fcmDelivery,
      PostgresDeviceStore devices,
      PostgresFcmDeliveryStore fcmDeliveries,
      ThreadPoolExecutor fcmSenderExecutor,
      java.util.Optional<ec.gob.sumak.notification.application.port.DeliveryDispatcher> dispatcher,
      SumakObservability observability,
      @Value("${sumak.notification.events.apply-timeout:PT30S}") Duration timeout,
      @Value("${sumak.notification.events.apply-retry-attempts:3}") int attempts,
      @Value("${sumak.notification.events.breaker-failure-threshold:5}") int failureThreshold,
      @Value("${sumak.notification.events.breaker-open-duration:PT30S}") Duration openDuration) {
    Executor executor = telegramSenderExecutor;
    return new ProcessDomainEventService(
        unitOfWork,
        mapper,
        requests,
        events,
        events,
        events,
        events,
        delivery,
        pipeline(
            "notification-event-apply",
            observability,
            timeout,
            attempts,
            failureThreshold,
            openDuration),
        executor,
        gateway.isPresent(),
        fcmDelivery
            .map(
                service ->
                    new ProcessDomainEventService.FcmChannel(
                        devices, fcmDeliveries, service, fcmSenderExecutor))
            .orElse(null),
        dispatcher.orElse(null),
        events);
  }

  /** Retry (outermost, with jitter), circuit breaker, then a timeout per attempt. */
  private static Policy pipeline(
      String name,
      SumakObservability observability,
      Duration timeout,
      int attempts,
      int failureThreshold,
      Duration openDuration) {
    return ResiliencePipeline.builder(name, Idempotency.IDEMPOTENT)
        .telemetry(ResilienceTelemetry.of(observability))
        .retry(
            new RetryConfig(
                attempts,
                Duration.ofMillis(200),
                2.0,
                Duration.ofSeconds(2),
                EventProcessingConfiguration::isTransient))
        .circuitBreaker(
            new CircuitBreakerConfig(
                failureThreshold, openDuration, 2, EventProcessingConfiguration::isTransient))
        .timeout(timeout)
        .build();
  }
}
