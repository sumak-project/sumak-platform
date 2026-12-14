package ec.gob.sumak.notification.adapter.out;

import ec.gob.sumak.notification.application.InboxQueryService;
import ec.gob.sumak.notification.application.MarkReadService;
import ec.gob.sumak.notification.application.NotificationEventRecorder;
import ec.gob.sumak.notification.application.RequestNotificationService;
import ec.gob.sumak.notification.application.port.NotificationStoreException;
import ec.gob.sumak.notification.application.port.UnitOfWork;
import ec.gob.sumak.observability.SumakObservability;
import ec.gob.sumak.resilience.CircuitBreakerConfig;
import ec.gob.sumak.resilience.Idempotency;
import ec.gob.sumak.resilience.OperationTimeoutException;
import ec.gob.sumak.resilience.ResiliencePipeline;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import ec.gob.sumak.resilience.RetryConfig;
import java.time.Clock;
import java.time.Duration;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Wires the persistence adapter, the transaction boundary and the resilience pipelines. Reads and
 * the command writes are idempotent (reads by nature, writes by command id or by their own
 * semantics), so both may retry; a future outbound channel call (FCM, n8n/Telegram) must declare
 * its own pipeline and is non-idempotent unless protected by a delivery key.
 */
@Configuration(proxyBeanMethods = false)
class NotificationPersistenceConfiguration {

  /** Store errors and timeouts are transient; business outcomes never reach the policy. */
  static boolean isTechnical(Throwable failure) {
    return failure instanceof NotificationStoreException
        || failure instanceof OperationTimeoutException;
  }

  @Bean
  JdbcTemplate notificationJdbcTemplate(DataSource dataSource) {
    var jdbc = new JdbcTemplate(dataSource);
    // Last-resort bound below the pipeline timeout so a stuck statement frees its connection.
    jdbc.setQueryTimeout(5);
    return jdbc;
  }

  @Bean
  PostgresNotificationStore postgresNotificationStore(JdbcTemplate jdbc) {
    return new PostgresNotificationStore(jdbc);
  }

  @Bean
  PostgresOutboxStore postgresOutboxStore(JdbcTemplate jdbc) {
    return new PostgresOutboxStore(jdbc);
  }

  /** Rows are always written; they stay PENDING until the relay is enabled. */
  @Bean
  NotificationEventRecorder notificationEventRecorder(
      PostgresOutboxStore outbox, @Value("${SUMAK_ENV:dev}") String environment) {
    return new NotificationEventRecorder(outbox, Clock.systemUTC(), environment);
  }

  @Bean
  UnitOfWork unitOfWork(DataSource dataSource) {
    var template = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    return new TransactionalUnitOfWork(template);
  }

  @Bean
  InboxQueryService inboxQueryService(
      PostgresNotificationStore store,
      SumakObservability observability,
      @Value("${sumak.notification.read.timeout:PT2S}") Duration timeout,
      @Value("${sumak.notification.read.retry-attempts:3}") int attempts,
      @Value("${sumak.notification.read.breaker-failure-threshold:5}") int failureThreshold,
      @Value("${sumak.notification.read.breaker-open-duration:PT30S}") Duration openDuration) {
    var pipeline =
        pipeline(
            "notification-read", observability, timeout, attempts, failureThreshold, openDuration);
    return new InboxQueryService(store, pipeline, Clock.systemUTC());
  }

  @Bean
  RequestNotificationService requestNotificationService(
      UnitOfWork unitOfWork,
      PostgresNotificationStore store,
      NotificationEventRecorder recorder,
      SumakObservability observability,
      @Value("${sumak.notification.write.timeout:PT3S}") Duration timeout,
      @Value("${sumak.notification.write.retry-attempts:3}") int attempts,
      @Value("${sumak.notification.write.breaker-failure-threshold:5}") int failureThreshold,
      @Value("${sumak.notification.write.breaker-open-duration:PT30S}") Duration openDuration) {
    var pipeline =
        pipeline(
            "notification-request",
            observability,
            timeout,
            attempts,
            failureThreshold,
            openDuration);
    return new RequestNotificationService(
        unitOfWork, store, store, pipeline, Clock.systemUTC(), recorder);
  }

  @Bean
  MarkReadService markReadService(
      UnitOfWork unitOfWork,
      PostgresNotificationStore store,
      NotificationEventRecorder recorder,
      SumakObservability observability,
      @Value("${sumak.notification.write.timeout:PT3S}") Duration timeout,
      @Value("${sumak.notification.write.retry-attempts:3}") int attempts,
      @Value("${sumak.notification.write.breaker-failure-threshold:5}") int failureThreshold,
      @Value("${sumak.notification.write.breaker-open-duration:PT30S}") Duration openDuration) {
    var pipeline =
        pipeline(
            "notification-mark-read",
            observability,
            timeout,
            attempts,
            failureThreshold,
            openDuration);
    return new MarkReadService(unitOfWork, store, pipeline, Clock.systemUTC(), recorder);
  }

  /** Retry (outermost, with jitter), circuit breaker, then a timeout per attempt. */
  private static ResiliencePipeline pipeline(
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
                Duration.ofMillis(100),
                2.0,
                Duration.ofSeconds(1),
                NotificationPersistenceConfiguration::isTechnical))
        .circuitBreaker(
            new CircuitBreakerConfig(
                failureThreshold,
                openDuration,
                2,
                NotificationPersistenceConfiguration::isTechnical))
        .timeout(timeout)
        .build();
  }
}
