package ec.gob.sumak.engagement.adapter.out;

import ec.gob.sumak.engagement.application.CreateNewsService;
import ec.gob.sumak.engagement.application.ManageNewsService;
import ec.gob.sumak.engagement.application.NewsQueryService;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Wires the use cases. The one-off migration never builds it. */
@Configuration(proxyBeanMethods = false)
@Profile("!migration")
class PersistenceConfiguration {

  @Bean
  CreateNewsService createNewsService(
      JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
    return new CreateNewsService(
        new PostgresNewsRepository(jdbc),
        new PostgresIdempotencyStore(jdbc),
        new TransactionalUnitOfWork(new TransactionTemplate(transactionManager)),
        Clock.systemUTC());
  }

  @Bean
  ManageNewsService manageNewsService(
      JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
    return new ManageNewsService(
        new PostgresNewsRepository(jdbc),
        new PostgresIdempotencyStore(jdbc),
        new TransactionalUnitOfWork(new TransactionTemplate(transactionManager)),
        new PostgresOutboxStore(jdbc),
        Clock.systemUTC());
  }

  @Bean
  NewsQueryService newsQueryService(JdbcTemplate jdbc) {
    return new NewsQueryService(new PostgresNewsCatalog(jdbc));
  }
}
