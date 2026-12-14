package ec.gob.sumak.citizen.adapter.out;

import ec.gob.sumak.citizen.application.ApplyIdentityLinkedService;
import ec.gob.sumak.citizen.application.ProfileEventRecorder;
import ec.gob.sumak.citizen.application.port.OutboxStore;
import ec.gob.sumak.citizen.application.port.UnitOfWork;
import java.time.Clock;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Test seam: builds the production use case without widening the visibility of the adapters. */
public final class CitizenTestWiring {
  private CitizenTestWiring() {}

  public static ApplyIdentityLinkedService applyIdentityLinked(DataSource dataSource) {
    var jdbc = new JdbcTemplate(dataSource);
    var store = new PostgresCitizenStore(jdbc);
    return new ApplyIdentityLinkedService(
        unitOfWork(dataSource),
        store,
        store,
        Clock.systemUTC(),
        profileEventRecorder(dataSource, "dev"));
  }

  public static UnitOfWork unitOfWork(DataSource dataSource) {
    return new TransactionalUnitOfWork(
        new TransactionTemplate(new DataSourceTransactionManager(dataSource)));
  }

  public static ProfileEventRecorder profileEventRecorder(
      DataSource dataSource, String environment) {
    return new ProfileEventRecorder(
        new PostgresOutboxStore(new JdbcTemplate(dataSource)), Clock.systemUTC(), environment);
  }

  public static OutboxStore outboxStore(DataSource dataSource) {
    return new PostgresOutboxStore(new JdbcTemplate(dataSource));
  }
}
