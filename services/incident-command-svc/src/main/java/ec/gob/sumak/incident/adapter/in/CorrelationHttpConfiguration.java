package ec.gob.sumak.incident.adapter.in;

import ec.gob.sumak.logging.web.CorrelationWebFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class CorrelationHttpConfiguration {

  @Bean
  CorrelationWebFilter correlationWebFilter() {
    return new CorrelationWebFilter();
  }
}
