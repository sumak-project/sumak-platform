package ec.gob.sumak.ballot.adapter.out;

import ec.gob.sumak.ballot.application.InstallBallotSnapshotService;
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
  InstallBallotSnapshotService installBallotSnapshotService(
      JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
    return new InstallBallotSnapshotService(
        new PostgresSnapshotRepository(jdbc),
        new PostgresIdempotencyStore(jdbc),
        new TransactionalUnitOfWork(new TransactionTemplate(transactionManager)));
  }
}
