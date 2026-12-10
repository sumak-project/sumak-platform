package ec.gob.sumak.bffadmin.telegram;

import io.opentelemetry.api.OpenTelemetry;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class NotificationBackendConfiguration {

  @Bean
  NotificationBackend notificationBackend(
      @Value("${sumak.bff-admin.notification.grpc.target}") String target,
      @Value("${sumak.bff-admin.notification.grpc.service-token:}") String serviceToken,
      @Value("${sumak.bff-admin.notification.grpc.query-deadline}") Duration queryDeadline,
      @Value("${sumak.bff-admin.notification.grpc.command-deadline}") Duration commandDeadline,
      OpenTelemetry telemetry) {
    return new NotificationBackend(target, serviceToken, queryDeadline, commandDeadline, telemetry);
  }
}
