package ec.gob.sumak.bffadmin.config;

import io.opentelemetry.api.OpenTelemetry;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class ConfigBackendConfiguration {

  @Bean
  ConfigBackend configBackend(
      @Value("${sumak.bff-admin.config.grpc.target}") String target,
      @Value("${sumak.bff-admin.config.grpc.query-deadline}") Duration queryDeadline,
      @Value("${sumak.bff-admin.config.grpc.command-deadline}") Duration commandDeadline,
      OpenTelemetry telemetry) {
    return new ConfigBackend(target, queryDeadline, commandDeadline, telemetry);
  }
}
