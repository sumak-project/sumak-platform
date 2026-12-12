package ec.gob.sumak.notification.adapter.in.http;

import ec.gob.sumak.notification.adapter.NotificationTelemetry;
import ec.gob.sumak.notification.application.TelegramLinkService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * Opens the signed inbound link endpoint only when both its credential and signing key are
 * configured; otherwise the "Connect with Telegram" completion is simply not reachable.
 */
@Configuration(proxyBeanMethods = false)
@Profile("!migration")
class TelegramLinkHttpConfiguration {

  @Bean
  @ConditionalOnExpression(
      "!'${sumak.notification.telegram.inbound.hmac-key:}'.isBlank()"
          + " && !'${sumak.notification.telegram.inbound.credential:}'.isBlank()")
  TelegramLinkHttpServer telegramLinkHttpServer(
      TelegramLinkService links,
      NotificationTelemetry telemetry,
      @Value("${sumak.notification.telegram.inbound.port:8081}") int port,
      @Value("${sumak.notification.telegram.inbound.credential:}") String credential,
      @Value("${sumak.notification.telegram.inbound.hmac-key:}") String hmacKey) {
    return new TelegramLinkHttpServer(
        new TelegramLinkEndpoint(links, telemetry, credential, hmacKey), port);
  }
}
