package ec.gob.sumak.incident.adapter.out;

import ec.gob.sumak.incident.application.IncidentQueryService;
import ec.gob.sumak.incident.application.LocationResultService;
import ec.gob.sumak.incident.application.ReportIncidentService;
import ec.gob.sumak.incident.application.StaleValidationService;
import ec.gob.sumak.incident.application.port.EventInbox;
import ec.gob.sumak.incident.application.port.IncidentStoreException;
import ec.gob.sumak.incident.application.port.UnitOfWork;
import ec.gob.sumak.messaging.JdbcInbox;
import java.time.Clock;
import java.time.Duration;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration(proxyBeanMethods = false)
@Profile("!migration")
class PersistenceConfiguration {

  @Bean
  JdbcTemplate incidentJdbcTemplate(DataSource dataSource) {
    var jdbc = new JdbcTemplate(dataSource);
    jdbc.setQueryTimeout(5);
    return jdbc;
  }

  @Bean
  PostgresIncidentStore postgresIncidentStore(JdbcTemplate jdbc) {
    return new PostgresIncidentStore(jdbc);
  }

  @Bean
  PostgresOutboxStore postgresOutboxStore(JdbcTemplate jdbc) {
    return new PostgresOutboxStore(jdbc);
  }

  @Bean
  EventInbox eventInbox(JdbcTemplate jdbc) {
    var inbox = new JdbcInbox(jdbc, IncidentStoreException::new);
    return inbox::register;
  }

  @Bean
  UnitOfWork unitOfWork(DataSource dataSource) {
    return new TransactionalUnitOfWork(
        new TransactionTemplate(new DataSourceTransactionManager(dataSource)));
  }

  @Bean
  ReportIncidentService reportIncidentService(
      UnitOfWork unitOfWork, PostgresIncidentStore store, PostgresOutboxStore outbox) {
    return new ReportIncidentService(unitOfWork, store, store, outbox, Clock.systemUTC());
  }

  @Bean
  IncidentQueryService incidentQueryService(PostgresIncidentStore store) {
    return new IncidentQueryService(store);
  }

  @Bean
  LocationResultService locationResultService(
      UnitOfWork unitOfWork,
      EventInbox inbox,
      PostgresIncidentStore store,
      PostgresOutboxStore outbox) {
    return new LocationResultService(unitOfWork, inbox, store, outbox, Clock.systemUTC());
  }

  @Bean
  StaleValidationService staleValidationService(
      PostgresIncidentStore store,
      @Value("${sumak.incident.validation.stale-after:PT24H}") Duration staleAfter) {
    return new StaleValidationService(store, staleAfter, Clock.systemUTC());
  }
}
