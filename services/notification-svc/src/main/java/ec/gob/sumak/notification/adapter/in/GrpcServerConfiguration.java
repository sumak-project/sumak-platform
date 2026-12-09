package ec.gob.sumak.notification.adapter.in;

import ec.gob.sumak.notification.adapter.NotificationTelemetry;
import ec.gob.sumak.notification.application.DeviceDestinationService;
import ec.gob.sumak.notification.application.InboxQueryService;
import ec.gob.sumak.notification.application.MarkReadService;
import ec.gob.sumak.notification.application.RequestNotificationService;
import ec.gob.sumak.notification.application.TelegramDestinationService;
import ec.gob.sumak.notification.application.TelegramLinkService;
import io.grpc.ServerBuilder;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Exposes the use cases through gRPC. The one-off migration never opens the listener. */
@Configuration(proxyBeanMethods = false)
@Profile("!migration")
class GrpcServerConfiguration {
  private static final Logger LOG = LoggerFactory.getLogger(GrpcServerConfiguration.class);

  @Bean
  NotificationGrpcService notificationGrpcService(
      RequestNotificationService requests,
      InboxQueryService queries,
      MarkReadService markRead,
      TelegramDestinationService destinations,
      TelegramLinkService links,
      DeviceDestinationService devices,
      NotificationTelemetry telemetry) {
    return new NotificationGrpcService(
        requests, queries, markRead, destinations, links, devices, telemetry);
  }

  @Bean
  @ConditionalOnProperty(
      name = "sumak.notification.grpc.enabled",
      havingValue = "true",
      matchIfMissing = true)
  NotificationGrpcServer notificationGrpcServer(
      NotificationGrpcService service,
      @Value("${sumak.notification.grpc.port:9090}") int port,
      @Value("${sumak.notification.grpc.shutdown-grace:PT10S}") Duration shutdownGrace,
      @Value("${sumak.notification.grpc.service-token:}") String serviceToken) {
    if (serviceToken.isBlank()) {
      LOG.atWarn()
          .addKeyValue("operation", "grpc_server_config")
          .addKeyValue("error_code", "SERVICE_TOKEN_MISSING")
          .log("No service credential configured: every gRPC call will be refused");
    }
    return new NotificationGrpcServer(
        ServerBuilder.forPort(port),
        service,
        new ServiceCredentialInterceptor(serviceToken),
        shutdownGrace);
  }
}
