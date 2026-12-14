package ec.gob.sumak.notification.adapter.in.http;

import ec.gob.sumak.logging.web.CorrelationWebFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Echoes {@code x-correlation-id} on WebFlux (actuator) responses (SCRUM-195). */
@Configuration(proxyBeanMethods = false)
class CorrelationHttpConfiguration {

  @Bean
  CorrelationWebFilter correlationWebFilter() {
    return new CorrelationWebFilter();
  }
}
