package ec.gob.sumak.budget.adapter.out;

import ec.gob.sumak.budget.application.AddBudgetLineService;
import ec.gob.sumak.budget.application.AddBudgetProgramService;
import ec.gob.sumak.budget.application.AddFundingSourceService;
import ec.gob.sumak.budget.application.CloseFiscalYearService;
import ec.gob.sumak.budget.application.CreateBudgetVersionService;
import ec.gob.sumak.budget.application.CreateFiscalYearService;
import ec.gob.sumak.budget.application.PublishBudgetVersionService;
import ec.gob.sumak.budget.application.PublishedBudgetsQueryService;
import ec.gob.sumak.budget.application.ReserveFundsService;
import ec.gob.sumak.budget.application.port.UnitOfWork;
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
  PostgresBudgetStore postgresBudgetStore(JdbcTemplate jdbc) {
    return new PostgresBudgetStore(jdbc);
  }

  @Bean
  PostgresOutboxStore postgresOutboxStore(JdbcTemplate jdbc) {
    return new PostgresOutboxStore(jdbc);
  }

  @Bean
  PostgresFundsOutbox postgresFundsOutbox(JdbcTemplate jdbc) {
    return new PostgresFundsOutbox(jdbc);
  }

  @Bean
  ReserveFundsService reserveFundsService(
      JdbcTemplate jdbc, PostgresFundsOutbox outbox, UnitOfWork unit) {
    var funds = new PostgresFundsStore(jdbc);
    return new ReserveFundsService(
        new PostgresFundsInbox(jdbc),
        funds,
        funds,
        outbox,
        unit,
        Clock.systemUTC(),
        UUID::randomUUID);
  }

  @Bean
  UnitOfWork unitOfWork(PlatformTransactionManager transactionManager) {
    return new TransactionalUnitOfWork(new TransactionTemplate(transactionManager));
  }

  @Bean
  CreateFiscalYearService createFiscalYearService(PostgresBudgetStore store, UnitOfWork unit) {
    return new CreateFiscalYearService(store, store, unit);
  }

  @Bean
  CreateBudgetVersionService createBudgetVersionService(
      PostgresBudgetStore store, UnitOfWork unit) {
    return new CreateBudgetVersionService(store, store, store, unit);
  }

  @Bean
  AddFundingSourceService addFundingSourceService(PostgresBudgetStore store, UnitOfWork unit) {
    return new AddFundingSourceService(store, store, store, unit);
  }

  @Bean
  AddBudgetProgramService addBudgetProgramService(PostgresBudgetStore store, UnitOfWork unit) {
    return new AddBudgetProgramService(store, store, store, unit);
  }

  @Bean
  AddBudgetLineService addBudgetLineService(PostgresBudgetStore store, UnitOfWork unit) {
    return new AddBudgetLineService(store, store, store, store, store, store, store, unit);
  }

  @Bean
  PublishBudgetVersionService publishBudgetVersionService(
      PostgresBudgetStore store, PostgresOutboxStore outbox, UnitOfWork unit) {
    return new PublishBudgetVersionService(store, store, store, outbox, unit, Clock.systemUTC());
  }

  @Bean
  CloseFiscalYearService closeFiscalYearService(PostgresBudgetStore store, UnitOfWork unit) {
    return new CloseFiscalYearService(store, store, unit);
  }

  @Bean
  PublishedBudgetsQueryService publishedBudgetsQueryService(PostgresBudgetStore store) {
    return new PublishedBudgetsQueryService(store);
  }
}
