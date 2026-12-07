package ec.gob.sumak.citizen.adapter.in;

import ec.gob.sumak.citizen.adapter.CitizenTelemetry;
import ec.gob.sumak.citizen.application.ProfileQueryService;
import ec.gob.sumak.citizen.application.UpdateMyConsentUseCase;
import ec.gob.sumak.citizen.application.UpdateMyProfileUseCase;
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
  CitizenGrpcService citizenGrpcService(
      ProfileQueryService profiles,
      UpdateMyProfileUseCase updates,
      UpdateMyConsentUseCase consents,
      CitizenTelemetry telemetry) {
    return new CitizenGrpcService(profiles, updates, consents, telemetry);
  }

  @Bean
  @ConditionalOnProperty(
      name = "sumak.citizen.grpc.enabled",
      havingValue = "true",
      matchIfMissing = true)
  CitizenGrpcServer citizenGrpcServer(
      CitizenGrpcService service,
      @Value("${sumak.citizen.grpc.port:9090}") int port,
      @Value("${sumak.citizen.grpc.shutdown-grace:PT10S}") Duration shutdownGrace,
      @Value("${sumak.citizen.grpc.service-token:}") String serviceToken) {
    if (serviceToken.isBlank()) {
      LOG.atWarn()
          .addKeyValue("operation", "grpc_server_config")
          .addKeyValue("error_code", "SERVICE_TOKEN_MISSING")
          .log("No service credential configured: every gRPC call will be refused");
    }
    return new CitizenGrpcServer(
        ServerBuilder.forPort(port),
        service,
        new ServiceCredentialInterceptor(serviceToken),
        shutdownGrace);
  }
}
