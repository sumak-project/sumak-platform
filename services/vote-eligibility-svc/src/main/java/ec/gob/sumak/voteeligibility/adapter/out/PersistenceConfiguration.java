package ec.gob.sumak.voteeligibility.adapter.out;

import ec.gob.sumak.voteeligibility.application.CreateVoteProcessService;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Wires the command side. The one-off migration never builds it. */
@Configuration(proxyBeanMethods = false)
@Profile("!migration")
class PersistenceConfiguration {

  @Bean
  CreateVoteProcessService createVoteProcessService(
      JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
    return new CreateVoteProcessService(
        new PostgresVoteProcessRepository(jdbc),
        new PostgresIdempotencyStore(jdbc),
        new TransactionalUnitOfWork(new TransactionTemplate(transactionManager)),
        Clock.systemUTC());
  }
}
