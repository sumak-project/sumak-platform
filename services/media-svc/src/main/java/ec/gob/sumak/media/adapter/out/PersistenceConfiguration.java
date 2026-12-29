package ec.gob.sumak.media.adapter.out;

import ec.gob.sumak.media.application.CompleteMediaValidationService;
import ec.gob.sumak.media.application.ConfirmMediaUploadService;
import ec.gob.sumak.media.application.CreateUploadIntentService;
import ec.gob.sumak.media.application.ExpireUploadIntentsService;
import ec.gob.sumak.media.application.RefreshUploadIntentService;
import ec.gob.sumak.media.application.UploadPolicy;
import ec.gob.sumak.media.application.port.StorageGateway;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration(proxyBeanMethods = false)
class PersistenceConfiguration {

  @Bean
  PostgresMediaStore postgresMediaStore(JdbcTemplate jdbc) {
    return new PostgresMediaStore(jdbc);
  }

  @Bean
  PostgresOutboxStore postgresOutboxStore(JdbcTemplate jdbc) {
    return new PostgresOutboxStore(jdbc);
  }

  /** Refuse-all default: used whenever no S3 bucket is configured. */
  @Bean
  @ConditionalOnExpression("'${sumak.media.storage.s3.buckets:}'.trim() == ''")
  StorageGateway storageGateway() {
    return new UnavailableStorageGateway();
  }

  @Bean
  UploadPolicy uploadPolicy(@Value("${sumak.media.upload.limits}") String limits) {
    return UploadPolicy.parse(limits);
  }

  @Bean
  CreateUploadIntentService createUploadIntentService(
      PostgresMediaStore store,
      StorageGateway storage,
      UploadPolicy policy,
      @Value("${sumak.media.upload.ttl:PT300S}") Duration ttl,
      PlatformTransactionManager transactionManager) {
    return new CreateUploadIntentService(
        store,
        store,
        storage,
        new TransactionalUnitOfWork(new TransactionTemplate(transactionManager)),
        Clock.systemUTC(),
        policy,
        ttl);
  }

  @Bean
  RefreshUploadIntentService refreshUploadIntentService(
      PostgresMediaStore store,
      StorageGateway storage,
      @Value("${sumak.media.upload.ttl:PT300S}") Duration ttl,
      PlatformTransactionManager transactionManager) {
    return new RefreshUploadIntentService(
        store,
        storage,
        new TransactionalUnitOfWork(new TransactionTemplate(transactionManager)),
        Clock.systemUTC(),
        ttl);
  }

  @Bean
  CompleteMediaValidationService completeMediaValidationService(
      PostgresMediaStore store,
      PostgresOutboxStore outbox,
      PlatformTransactionManager transactionManager) {
    return new CompleteMediaValidationService(
        store,
        store,
        outbox,
        new TransactionalUnitOfWork(new TransactionTemplate(transactionManager)),
        Clock.systemUTC(),
        UUID::randomUUID);
  }

  @Bean
  ExpireUploadIntentsService expireUploadIntentsService(
      PostgresMediaStore store,
      PostgresOutboxStore outbox,
      StorageGateway storage,
      @Value("${sumak.media.expiry.grace:PT1H}") Duration grace,
      @Value("${sumak.media.expiry.batch-size:50}") int batchSize,
      PlatformTransactionManager transactionManager) {
    return new ExpireUploadIntentsService(
        store,
        storage,
        outbox,
        new TransactionalUnitOfWork(new TransactionTemplate(transactionManager)),
        Clock.systemUTC(),
        UUID::randomUUID,
        grace,
        batchSize);
  }

  @Bean
  ConfirmMediaUploadService confirmMediaUploadService(
      PostgresMediaStore store,
      PostgresOutboxStore outbox,
      StorageGateway storage,
      PlatformTransactionManager transactionManager) {
    return new ConfirmMediaUploadService(
        store,
        store,
        storage,
        outbox,
        new TransactionalUnitOfWork(new TransactionTemplate(transactionManager)),
        Clock.systemUTC(),
        UUID::randomUUID);
  }
}
