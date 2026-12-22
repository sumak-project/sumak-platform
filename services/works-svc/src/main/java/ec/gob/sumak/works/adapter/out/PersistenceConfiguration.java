package ec.gob.sumak.works.adapter.out;

import ec.gob.sumak.works.application.PublishWorkService;
import ec.gob.sumak.works.application.PublishedWorksQueryService;
import java.time.Clock;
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
  PublishedWorksQueryService publishedWorksQueryService(PostgresWorkStore works) {
    return new PublishedWorksQueryService(works);
  }
}
