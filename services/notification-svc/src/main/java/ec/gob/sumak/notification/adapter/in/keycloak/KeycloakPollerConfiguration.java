package ec.gob.sumak.notification.adapter.in.keycloak;

import ec.gob.sumak.notification.application.ProcessDomainEventService;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * Off unless {@code NOTIFICATION_KEYCLOAK_BASE_URL} is set. When on, incomplete settings stop the
 * startup (fail fast); HTTP needs {@code NOTIFICATION_KEYCLOAK_ALLOW_HTTP=true} (local only).
 */
@Configuration(proxyBeanMethods = false)
@Profile("!migration")
@ConditionalOnExpression("!'${sumak.notification.keycloak.base-url:}'.isBlank()")
class KeycloakPollerConfiguration {

  @Bean
  KeycloakEventPoller keycloakEventPoller(
      ProcessDomainEventService service,
      @Value("${sumak.notification.keycloak.base-url}") String baseUrl,
      @Value("${sumak.notification.keycloak.realm:}") String realm,
      @Value("${sumak.notification.keycloak.client-id:}") String clientId,
      @Value("${sumak.notification.keycloak.client-secret:}") String clientSecret,
      @Value("${sumak.notification.keycloak.allow-http:false}") boolean allowHttp,
      @Value("${sumak.notification.keycloak.user.realm:}") String userRealm,
      @Value("${sumak.notification.keycloak.user.name:}") String userName,
      @Value("${sumak.notification.keycloak.user.password:}") String userPassword,
      @Value("${sumak.notification.keycloak.poll-interval:PT5S}") Duration interval,
      @Value("${sumak.notification.keycloak.lookback:PT5M}") Duration lookback) {
    var clock = Clock.systemUTC();
    var client = new KeycloakEventsClient(baseUrl, realm, clientId, clientSecret, allowHttp, clock);
    if (!userName.isBlank()) {
      if (userRealm.isBlank()) {
        throw new IllegalStateException(
            "NOTIFICATION_KEYCLOAK_USER_REALM is required with NOTIFICATION_KEYCLOAK_USER_NAME");
      }
      client.passwordGrant(userRealm, userName, userPassword);
    }
    return new KeycloakEventPoller(
        client, KeycloakEventPoller.sink(service), interval, lookback, clock);
  }
}
