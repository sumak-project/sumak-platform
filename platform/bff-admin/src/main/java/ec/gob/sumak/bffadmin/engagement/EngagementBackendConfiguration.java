package ec.gob.sumak.bffadmin.engagement;

import ec.gob.sumak.bffadmin.identity.IdentityBackend;
import ec.gob.sumak.observability.SumakObservability;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import io.opentelemetry.api.OpenTelemetry;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class EngagementBackendConfiguration {

  @Bean
  EngagementBackend engagementBackend(
      @Value("${sumak.bff-admin.engagement.grpc.target}") String target,
      @Value("${sumak.bff-admin.engagement.grpc.service-token:}") String serviceToken,
      @Value("${sumak.bff-admin.engagement.grpc.query-deadline}") Duration queryDeadline,
      @Value("${sumak.bff-admin.engagement.grpc.command-deadline}") Duration commandDeadline,
      OpenTelemetry telemetry,
      SumakObservability observability) {
    return new EngagementBackend(
        target,
        serviceToken,
        queryDeadline,
        commandDeadline,
        telemetry,
        ResilienceTelemetry.of(observability));
  }

  @Bean
  EngagementAdminGate engagementAdminGate(IdentityBackend identity) {
    return new EngagementAdminGate(identity);
  }
}
