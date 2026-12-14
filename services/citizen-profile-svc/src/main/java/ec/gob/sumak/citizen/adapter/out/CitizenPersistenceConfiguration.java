package ec.gob.sumak.citizen.adapter.out;

import ec.gob.sumak.citizen.application.ApplyIdentityLinkedService;
import ec.gob.sumak.citizen.application.ProfileEventRecorder;
import ec.gob.sumak.citizen.application.ProfileQueryService;
import ec.gob.sumak.citizen.application.UpdateMyConsentService;
import ec.gob.sumak.citizen.application.UpdateMyProfileService;
import ec.gob.sumak.citizen.application.port.ProfileStoreException;
import ec.gob.sumak.citizen.application.port.UnitOfWork;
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

/** Wires the persistence adapter, the transaction boundary and the read resilience pipeline. */
@Configuration(proxyBeanMethods = false)
class CitizenPersistenceConfiguration {

  /** Store errors and timeouts are transient; business absence never reaches the policy. */
  static boolean isTechnical(Throwable failure) {
    return failure instanceof ProfileStoreException || failure instanceof OperationTimeoutException;
  }

  @Bean
  JdbcTemplate citizenJdbcTemplate(DataSource dataSource) {
    var jdbc = new JdbcTemplate(dataSource);
    // Last-resort bound below the pipeline timeout so a stuck statement frees its connection.
    jdbc.setQueryTimeout(5);
    return jdbc;
  }

  @Bean
  PostgresCitizenStore postgresCitizenStore(JdbcTemplate jdbc) {
    return new PostgresCitizenStore(jdbc);
  }

  @Bean
  UnitOfWork unitOfWork(DataSource dataSource) {
    var template = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    return new TransactionalUnitOfWork(template);
  }

  @Bean
  PostgresOutboxStore postgresOutboxStore(JdbcTemplate jdbc) {
    return new PostgresOutboxStore(jdbc);
  }

  @Bean
  ProfileEventRecorder profileEventRecorder(
      PostgresOutboxStore outbox, @Value("${SUMAK_ENV:dev}") String environment) {
    return new ProfileEventRecorder(outbox, Clock.systemUTC(), environment);
  }

  @Bean
  ApplyIdentityLinkedService applyIdentityLinkedService(
      UnitOfWork unitOfWork, PostgresCitizenStore store, ProfileEventRecorder events) {
    return new ApplyIdentityLinkedService(unitOfWork, store, store, Clock.systemUTC(), events);
  }

  @Bean
  UpdateMyProfileService updateMyProfileService(
      UnitOfWork unitOfWork, PostgresCitizenStore store, ProfileEventRecorder events) {
    return new UpdateMyProfileService(unitOfWork, store, store, events, Clock.systemUTC());
  }

  @Bean
  UpdateMyConsentService updateMyConsentService(
      UnitOfWork unitOfWork, PostgresCitizenStore store, ProfileEventRecorder events) {
    return new UpdateMyConsentService(unitOfWork, store, store, store, events, Clock.systemUTC());
  }

  /**
   * The profile read is idempotent, so it may retry: retry (outermost, with jitter), circuit
   * breaker, then a timeout per attempt. Only store failures count; a missing profile never does.
   */
  @Bean
  ProfileQueryService profileQueryService(
      PostgresCitizenStore store,
      SumakObservability observability,
      @Value("${sumak.citizen.read.timeout:PT2S}") Duration timeout,
      @Value("${sumak.citizen.read.retry-attempts:3}") int attempts,
      @Value("${sumak.citizen.read.breaker-failure-threshold:5}") int failureThreshold,
      @Value("${sumak.citizen.read.breaker-open-duration:PT30S}") Duration openDuration) {
    var pipeline =
        ResiliencePipeline.builder("citizen-profile-read", Idempotency.IDEMPOTENT)
            .telemetry(ResilienceTelemetry.of(observability))
            .retry(
                new RetryConfig(
                    attempts,
                    Duration.ofMillis(100),
                    2.0,
                    Duration.ofSeconds(1),
                    CitizenPersistenceConfiguration::isTechnical))
            .circuitBreaker(
                new CircuitBreakerConfig(
                    failureThreshold,
                    openDuration,
                    2,
                    CitizenPersistenceConfiguration::isTechnical))
            .timeout(timeout)
            .build();
    return new ProfileQueryService(store, pipeline);
  }
}
