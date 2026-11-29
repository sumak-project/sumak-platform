package ec.gob.sumak.config.adapter.out;

import ec.gob.sumak.config.application.PublishConfigurationRuleService;
import ec.gob.sumak.config.application.port.ConfigurationParameterRepository;
import ec.gob.sumak.config.application.port.ConfigurationPublicationStore;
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
  ConfigurationPublicationStore configurationPublicationStore(DataSource dataSource) {
    return new PostgresConfigurationPublicationStore(dataSource);
  }

  @Bean
  PublishConfigurationRuleService publishConfigurationRuleService(
      ConfigurationPublicationStore store) {
    return new PublishConfigurationRuleService(store, Clock.systemUTC());
  }
}
