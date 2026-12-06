package ec.gob.sumak.bffadmin.identity;

import io.opentelemetry.api.OpenTelemetry;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class IdentityBackendConfiguration {

  @Bean
  IdentityBackend identityBackend(
      @Value("${sumak.bff-admin.identity.grpc.target}") String target,
      @Value("${sumak.bff-admin.identity.grpc.query-deadline}") Duration queryDeadline,
      @Value("${sumak.bff-admin.identity.grpc.command-deadline}") Duration commandDeadline,
      OpenTelemetry telemetry) {
    return new IdentityBackend(target, queryDeadline, commandDeadline, telemetry);
  }
}
