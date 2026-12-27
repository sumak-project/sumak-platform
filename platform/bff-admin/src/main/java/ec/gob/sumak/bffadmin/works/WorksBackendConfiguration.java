package ec.gob.sumak.bffadmin.works;

import ec.gob.sumak.observability.SumakObservability;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import io.opentelemetry.api.OpenTelemetry;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class WorksBackendConfiguration {

  @Bean
  WorksBackend worksBackend(
      @Value("${sumak.bff-admin.works.grpc.target}") String target,
      @Value("${sumak.bff-admin.works.grpc.query-deadline}") Duration queryDeadline,
      @Value("${sumak.bff-admin.works.grpc.command-deadline}") Duration commandDeadline,
      OpenTelemetry telemetry,
      SumakObservability observability) {
    return new WorksBackend(
        target, queryDeadline, commandDeadline, telemetry, ResilienceTelemetry.of(observability));
  }
}
