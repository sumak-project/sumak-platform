package ec.gob.sumak.bffadmin.citizen;

import ec.gob.sumak.observability.SumakObservability;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import io.opentelemetry.api.OpenTelemetry;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class CitizenBackendConfiguration {

  @Bean
  IncidentBackend incidentBackend(
      @Value("${sumak.bff-admin.incident.grpc.target}") String target,
      @Value("${sumak.bff-admin.incident.grpc.service-token:}") String serviceToken,
      @Value("${sumak.bff-admin.incident.grpc.query-deadline}") Duration queryDeadline,
      @Value("${sumak.bff-admin.incident.grpc.command-deadline}") Duration commandDeadline,
      OpenTelemetry telemetry,
      SumakObservability observability) {
    return new IncidentBackend(
        target,
        serviceToken,
        queryDeadline,
        commandDeadline,
        telemetry,
        ResilienceTelemetry.of(observability));
  }

  @Bean
  GeoBackend geoBackend(
      @Value("${sumak.bff-admin.geo.grpc.target}") String target,
      @Value("${sumak.bff-admin.geo.grpc.service-token:}") String serviceToken,
      @Value("${sumak.bff-admin.geo.grpc.query-deadline}") Duration queryDeadline,
      @Value("${sumak.bff-admin.geo.grpc.command-deadline}") Duration commandDeadline,
      OpenTelemetry telemetry,
      SumakObservability observability) {
    return new GeoBackend(
        target,
        serviceToken,
        queryDeadline,
        commandDeadline,
        telemetry,
        ResilienceTelemetry.of(observability));
  }

  @Bean
  MediaBackend mediaBackend(
      @Value("${sumak.bff-admin.media.grpc.target}") String target,
      @Value("${sumak.bff-admin.media.grpc.query-deadline}") Duration queryDeadline,
      @Value("${sumak.bff-admin.media.grpc.command-deadline}") Duration commandDeadline,
      OpenTelemetry telemetry,
      SumakObservability observability) {
    return new MediaBackend(
        target, queryDeadline, commandDeadline, telemetry, ResilienceTelemetry.of(observability));
  }
}
