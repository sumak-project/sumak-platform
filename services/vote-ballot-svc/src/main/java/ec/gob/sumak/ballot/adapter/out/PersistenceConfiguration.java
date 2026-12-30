package ec.gob.sumak.ballot.adapter.out;

import ec.gob.sumak.ballot.application.InstallBallotSnapshotService;
import ec.gob.sumak.ballot.application.SealBallotSetService;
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
  PostgresSnapshotRepository snapshotRepository(JdbcTemplate jdbc) {
    return new PostgresSnapshotRepository(jdbc);
  }

  @Bean
  PostgresIdempotencyStore idempotencyStore(JdbcTemplate jdbc) {
    return new PostgresIdempotencyStore(jdbc);
  }

  @Bean
  TransactionalUnitOfWork unitOfWork(PlatformTransactionManager transactionManager) {
    return new TransactionalUnitOfWork(new TransactionTemplate(transactionManager));
  }

  @Bean
  InstallBallotSnapshotService installBallotSnapshotService(
      PostgresSnapshotRepository snapshots,
      PostgresIdempotencyStore idempotency,
      TransactionalUnitOfWork unitOfWork) {
    return new InstallBallotSnapshotService(snapshots, idempotency, unitOfWork);
  }

  @Bean
  SealBallotSetService sealBallotSetService(
      JdbcTemplate jdbc,
      PostgresSnapshotRepository snapshots,
      PostgresIdempotencyStore idempotency,
      TransactionalUnitOfWork unitOfWork) {
    return new SealBallotSetService(
        snapshots,
        new PostgresSealRepository(jdbc),
        new PostgresBallotSetReader(jdbc),
        new PostgresOutboxStore(jdbc),
        idempotency,
        unitOfWork,
        Clock.systemUTC());
  }
}
