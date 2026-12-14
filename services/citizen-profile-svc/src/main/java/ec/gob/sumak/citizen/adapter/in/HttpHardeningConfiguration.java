package ec.gob.sumak.citizen.adapter.in;

import ec.gob.sumak.logging.web.CorrelationWebFilter;
import ec.gob.sumak.support.NoStoreResponses;
import org.springframework.boot.reactor.netty.NettyReactiveWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The only HTTP surface is technical health; responses are never cached. */
@Configuration(proxyBeanMethods = false)
class HttpHardeningConfiguration {

  @Bean
  CorrelationWebFilter correlationWebFilter() {
    return new CorrelationWebFilter();
  }

  @Bean
  WebServerFactoryCustomizer<NettyReactiveWebServerFactory> noStoreResponses() {
    return factory -> factory.addServerCustomizers(NoStoreResponses::addTo);
  }
}
