package ec.gob.sumak.citizen.adapter.out;

import ec.gob.sumak.citizen.application.ApplyIdentityLinkedService;
import java.time.Clock;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Test seam: builds the production use case without widening the visibility of the adapters. */
public final class CitizenTestWiring {
  private CitizenTestWiring() {}

  public static ApplyIdentityLinkedService applyIdentityLinked(DataSource dataSource) {
    var store = new PostgresCitizenStore(new JdbcTemplate(dataSource));
    var unitOfWork =
        new TransactionalUnitOfWork(
            new TransactionTemplate(new DataSourceTransactionManager(dataSource)));
    return new ApplyIdentityLinkedService(unitOfWork, store, store, Clock.systemUTC());
  }
}
