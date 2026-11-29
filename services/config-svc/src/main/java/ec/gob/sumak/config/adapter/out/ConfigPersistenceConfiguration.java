package ec.gob.sumak.config.adapter.out;

import ec.gob.sumak.config.application.AgeBounds;
import ec.gob.sumak.config.application.AgeThresholdQueryService;
import ec.gob.sumak.config.application.ConfigurationQueryService;
import ec.gob.sumak.config.application.PublishConfigurationRuleService;
import ec.gob.sumak.config.application.UpdateAgeThresholdsService;
import ec.gob.sumak.config.application.port.ConfigurationHistory;
import ec.gob.sumak.config.application.port.ConfigurationParameterRepository;
import ec.gob.sumak.config.application.port.ConfigurationPublicationStore;
import ec.gob.sumak.config.application.port.ConfigurationRevisionQuery;
import java.time.Clock;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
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

  /** Both bounds or neither: without them every new update is refused. */
  @Bean
  UpdateAgeThresholdsService updateAgeThresholdsService(
      ConfigurationParameterRepository parameters,
      ConfigurationHistory history,
      PublishConfigurationRuleService publication,
      @Value("${sumak.config.age-thresholds.demo-bounds.min:}") String min,
      @Value("${sumak.config.age-thresholds.demo-bounds.max:}") String max) {
    return new UpdateAgeThresholdsService(
        parameters, history, publication, bounds(min.strip(), max.strip()), Clock.systemUTC());
  }

  static AgeBounds bounds(String min, String max) {
    if (min.isEmpty() && max.isEmpty()) {
      return null;
    }
    if (min.isEmpty() || max.isEmpty()) {
      throw new IllegalStateException("configure both age bounds or neither");
    }
    return new AgeBounds(Integer.parseInt(min), Integer.parseInt(max));
  }

  @Bean
  AgeThresholdQueryService ageThresholdQueryService(ConfigurationQueryService configuration) {
    return new AgeThresholdQueryService(configuration, Clock.systemUTC());
  }
}
