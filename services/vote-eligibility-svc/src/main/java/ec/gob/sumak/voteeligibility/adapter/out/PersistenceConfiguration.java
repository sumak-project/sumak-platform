package ec.gob.sumak.voteeligibility.adapter.out;

import ec.gob.sumak.voteeligibility.application.CreateVoteProcessService;
import ec.gob.sumak.voteeligibility.application.ManageVoteProcessService;
import ec.gob.sumak.voteeligibility.application.OpenVoteProcessService;
import ec.gob.sumak.voteeligibility.application.VoteProcessQueryService;
import ec.gob.sumak.voteeligibility.application.port.BallotSnapshotInstaller;
import ec.gob.sumak.voteeligibility.application.port.EligibilitySnapshotBuilder;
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

  /** SCOPED EXCEPTION: the stub is replaced when the registry-svc integration lands (ADR-0025). */
  @Bean
  EligibilitySnapshotBuilder eligibilitySnapshotBuilder() {
    return new StubEligibilitySnapshotBuilder();
  }

  @Bean
  OpenVoteProcessService openVoteProcessService(
      JdbcTemplate jdbc,
      PlatformTransactionManager transactionManager,
      EligibilitySnapshotBuilder snapshots,
      BallotSnapshotInstaller installer) {
    return new OpenVoteProcessService(
        new PostgresVoteProcessRepository(jdbc),
        new PostgresIdempotencyStore(jdbc),
        new TransactionalUnitOfWork(new TransactionTemplate(transactionManager)),
        new PostgresOutboxStore(jdbc),
        snapshots,
        installer,
        Clock.systemUTC());
  }

  @Bean
  ManageVoteProcessService manageVoteProcessService(
      JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
    return new ManageVoteProcessService(
        new PostgresVoteProcessRepository(jdbc),
        new PostgresIdempotencyStore(jdbc),
        new TransactionalUnitOfWork(new TransactionTemplate(transactionManager)),
        new PostgresOutboxStore(jdbc),
        Clock.systemUTC());
  }

  @Bean
  VoteProcessQueryService voteProcessQueryService(JdbcTemplate jdbc) {
    return new VoteProcessQueryService(new PostgresVoteProcessCatalog(jdbc));
  }
}
