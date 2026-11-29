package ec.gob.sumak.config.adapter.out;

import ec.gob.sumak.config.application.AgeThresholdQueryService;
import ec.gob.sumak.config.application.ConfigurationQueryService;
import ec.gob.sumak.config.application.PublishConfigurationRuleService;
import ec.gob.sumak.config.application.port.ConfigurationParameterRepository;
import ec.gob.sumak.config.application.port.ConfigurationPublicationStore;
import ec.gob.sumak.config.application.port.ConfigurationRevisionQuery;
import java.time.Clock;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class ConfigPersistenceConfiguration {
  @Bean
  ConfigurationParameterRepository configurationParameterRepository(DataSource dataSource) {
    return new PostgresConfigurationParameterRepository(dataSource);
  }

  @Bean
  PostgresConfigurationPublicationStore configurationPublicationStore(DataSource dataSource) {
    return new PostgresConfigurationPublicationStore(dataSource);
  }

  @Bean
  PublishConfigurationRuleService publishConfigurationRuleService(
      ConfigurationPublicationStore store) {
    return new PublishConfigurationRuleService(store, Clock.systemUTC());
  }

  @Bean
  ConfigurationQueryService configurationQueryService(ConfigurationRevisionQuery revisions) {
    return new ConfigurationQueryService(revisions, Clock.systemUTC());
  }

  @Bean
  AgeThresholdQueryService ageThresholdQueryService(ConfigurationQueryService configuration) {
    return new AgeThresholdQueryService(configuration, Clock.systemUTC());
  }
}
