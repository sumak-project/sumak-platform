package ec.gob.sumak.geo.adapter.out;

import ec.gob.sumak.geo.application.ParishQueryService;
import ec.gob.sumak.geo.application.ValidateIncidentLocationService;
import ec.gob.sumak.geo.application.port.UnitOfWork;
import java.time.Clock;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration(proxyBeanMethods = false)
class GeoPersistenceConfiguration {

  @Bean
  JdbcTemplate geoJdbcTemplate(DataSource dataSource) {
    var jdbc = new JdbcTemplate(dataSource);
    jdbc.setQueryTimeout(5);
    return jdbc;
  }

  @Bean
  UnitOfWork unitOfWork(DataSource dataSource) {
    return new TransactionalUnitOfWork(
        new TransactionTemplate(new DataSourceTransactionManager(dataSource)));
  }

  @Bean
  PostgresTerritoryReader postgresTerritoryReader(JdbcTemplate jdbc) {
    return new PostgresTerritoryReader(jdbc);
  }

  @Bean
  PostgresOutboxStore postgresOutboxStore(JdbcTemplate jdbc) {
    return new PostgresOutboxStore(jdbc);
  }

  @Bean
  ValidateIncidentLocationService validateIncidentLocationService(
      UnitOfWork unitOfWork,
      JdbcTemplate jdbc,
      PostgresTerritoryReader territory,
      PostgresOutboxStore outbox,
      @Value("${sumak.geo.max-accuracy-meters:100}") double maxAccuracyMeters) {
    return new ValidateIncidentLocationService(
        unitOfWork,
        new PostgresEventInbox(jdbc),
        territory,
        outbox,
        new ValidateIncidentLocationService.Rules(Clock.systemUTC(), maxAccuracyMeters));
  }

  @Bean
  ParishQueryService parishQueryService(PostgresTerritoryReader territory) {
    return new ParishQueryService(territory);
  }
}
