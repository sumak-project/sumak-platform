package ec.gob.sumak.works.adapter.out;

import ec.gob.sumak.works.application.ApplyFundsOutcomeService;
import ec.gob.sumak.works.application.ManageWorkService;
import ec.gob.sumak.works.application.PublishWorkService;
import ec.gob.sumak.works.application.PublishedWorksQueryService;
import ec.gob.sumak.works.application.RegisterPaymentVoucherService;
import java.time.Clock;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration(proxyBeanMethods = false)
class PersistenceConfiguration {

  @Bean
  PostgresWorkStore postgresWorkStore(JdbcTemplate jdbc) {
    return new PostgresWorkStore(jdbc);
  }

  @Bean
  PostgresOutboxStore postgresOutboxStore(JdbcTemplate jdbc) {
    return new PostgresOutboxStore(jdbc);
  }

  @Bean
  PublishWorkService publishWorkService(
      PostgresWorkStore works,
      PostgresOutboxStore outbox,
      PlatformTransactionManager transactionManager) {
    return new PublishWorkService(
        works,
        works,
        outbox,
        new TransactionalUnitOfWork(new TransactionTemplate(transactionManager)),
        Clock.systemUTC());
  }

  @Bean
  ManageWorkService manageWorkService(
      PostgresWorkStore works,
      PostgresOutboxStore outbox,
      PlatformTransactionManager transactionManager) {
    return new ManageWorkService(
        works,
        works,
        outbox,
        new TransactionalUnitOfWork(new TransactionTemplate(transactionManager)),
        Clock.systemUTC(),
        UUID::randomUUID);
  }

  @Bean
  PublishedWorksQueryService publishedWorksQueryService(PostgresWorkStore works) {
    return new PublishedWorksQueryService(works);
  }

  @Bean
  PostgresPaymentVouchers postgresPaymentVouchers(JdbcTemplate jdbc) {
    return new PostgresPaymentVouchers(jdbc);
  }

  @Bean
  PostgresVoucherOutbox postgresVoucherOutbox(JdbcTemplate jdbc) {
    return new PostgresVoucherOutbox(jdbc);
  }

  @Bean
  RegisterPaymentVoucherService registerPaymentVoucherService(
      PostgresWorkStore works,
      PostgresPaymentVouchers vouchers,
      PostgresVoucherOutbox outbox,
      PlatformTransactionManager transactionManager) {
    return new RegisterPaymentVoucherService(
        works,
        vouchers,
        outbox,
        new TransactionalUnitOfWork(new TransactionTemplate(transactionManager)),
        Clock.systemUTC(),
        UUID::randomUUID);
  }

  @Bean
  ApplyFundsOutcomeService applyFundsOutcomeService(
      PostgresPaymentVouchers vouchers,
      JdbcTemplate jdbc,
      PlatformTransactionManager transactionManager) {
    return new ApplyFundsOutcomeService(
        vouchers,
        new PostgresVoucherInbox(jdbc),
        new TransactionalUnitOfWork(new TransactionTemplate(transactionManager)));
  }
}
