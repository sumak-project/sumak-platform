package ec.gob.sumak.config.adapter.in;

import ec.gob.sumak.config.adapter.ConfigTelemetry;
import ec.gob.sumak.config.application.AgeThresholdQueryService;
import ec.gob.sumak.config.application.AuthorizeConfigAccessService;
import ec.gob.sumak.config.application.ConfigurationQueryService;
import ec.gob.sumak.config.application.UpdateAgeThresholdsService;
import io.grpc.ServerBuilder;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Exposes the use cases through gRPC. The one-off migration never opens the listener. */
@Configuration(proxyBeanMethods = false)
@Profile("!migration")
class GrpcServerConfiguration {

  @Bean
  ConfigGrpcService configGrpcService(
      AuthorizeConfigAccessService access,
      ConfigurationQueryService configuration,
      AgeThresholdQueryService ageThresholds,
      UpdateAgeThresholdsService ageThresholdUpdates,
      ConfigTelemetry telemetry) {
    return new ConfigGrpcService(
        access, configuration, ageThresholds, ageThresholdUpdates, telemetry);
  }

  @Bean
  @ConditionalOnProperty(
      name = "sumak.config.grpc.enabled",
      havingValue = "true",
      matchIfMissing = true)
  ConfigGrpcServer configGrpcServer(
      ConfigGrpcService service,
      @Value("${sumak.config.grpc.port:9090}") int port,
      @Value("${sumak.config.grpc.shutdown-grace:PT10S}") Duration shutdownGrace) {
    return new ConfigGrpcServer(ServerBuilder.forPort(port), service, shutdownGrace);
  }
}
