package ec.gob.sumak.gateway.notification;

import ec.gob.sumak.gateway.routing.PublicRoutes;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class LoginNotificationConfiguration {

  @Bean
  LoginNotifier loginNotifier(
      @Value("${sumak.gateway.login-notification.url:}") String url,
      @Value("${sumak.gateway.login-notification.credential:}") String credential,
      @Value("${sumak.gateway.login-notification.hmac-key:}") String hmacKey,
      @Value("${sumak.gateway.login-notification.min-interval:PT5S}") Duration minInterval) {
    return LoginNotifier.configured(url, credential, hmacKey, minInterval);
  }

  @Bean
  GlobalFilter loginNotificationFilter(PublicRoutes routes, LoginNotifier notifier) {
    return new LoginNotificationFilter(routes, notifier);
  }
}
