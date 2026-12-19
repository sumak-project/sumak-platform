package ec.gob.sumak.incident.adapter.in.grpc;

import ec.gob.sumak.incident.adapter.IncidentTelemetry;
import ec.gob.sumak.incident.application.IncidentQueryService;
import ec.gob.sumak.incident.application.ReportIncidentService;
import io.grpc.ServerBuilder;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("!migration")
class GrpcServerConfiguration {
  private static final Logger LOG = LoggerFactory.getLogger(GrpcServerConfiguration.class);

  @Bean
  IncidentGrpcService incidentGrpcService(
      ReportIncidentService reports, IncidentQueryService queries, IncidentTelemetry telemetry) {
    return new IncidentGrpcService(reports, queries, telemetry);
  }

  @Bean
  @ConditionalOnProperty(
      name = "sumak.incident.grpc.enabled",
      havingValue = "true",
      matchIfMissing = true)
  IncidentGrpcServer incidentGrpcServer(
      IncidentGrpcService service,
      @Value("${sumak.incident.grpc.port:9090}") int port,
      @Value("${sumak.incident.grpc.shutdown-grace:PT10S}") Duration shutdownGrace,
      @Value("${sumak.incident.grpc.service-token:}") String serviceToken) {
    if (serviceToken.isBlank()) {
      LOG.atWarn()
          .addKeyValue("operation", "grpc_server_config")
          .addKeyValue("error_code", "SERVICE_TOKEN_MISSING")
          .log("No service credential configured: every gRPC call will be refused");
    }
    return new IncidentGrpcServer(
        ServerBuilder.forPort(port),
        service,
        new ServiceCredentialInterceptor(serviceToken),
        shutdownGrace);
  }
}
