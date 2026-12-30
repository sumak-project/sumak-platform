package ec.gob.sumak.votetally.adapter.in;

import ec.gob.sumak.votetally.adapter.VoteTallyTelemetry;
import ec.gob.sumak.votetally.application.RegisterTallyRunService;
import io.grpc.ServerBuilder;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Exposes the use case through gRPC. The one-off migration never opens the listener. */
@Configuration(proxyBeanMethods = false)
@Profile("!migration")
class GrpcServerConfiguration {
  private static final Logger LOG = LoggerFactory.getLogger(GrpcServerConfiguration.class);

  @Bean
  VoteTallyGrpcService voteTallyGrpcService(
      RegisterTallyRunService registration, VoteTallyTelemetry telemetry) {
    return new VoteTallyGrpcService(registration, telemetry);
  }

  @Bean
  @ConditionalOnProperty(
      name = "sumak.votetally.grpc.enabled",
      havingValue = "true",
      matchIfMissing = true)
  VoteTallyGrpcServer voteTallyGrpcServer(
      VoteTallyGrpcService service,
      @Value("${sumak.votetally.grpc.port:9090}") int port,
      @Value("${sumak.votetally.grpc.shutdown-grace:PT10S}") Duration shutdownGrace,
      @Value("${sumak.votetally.grpc.service-token:}") String serviceToken) {
    if (serviceToken.isBlank()) {
      LOG.atWarn()
          .addKeyValue("operation", "grpc_server_config")
          .addKeyValue("error_code", "SERVICE_TOKEN_MISSING")
          .log("No service credential configured: every gRPC call will be refused");
    }
    return new VoteTallyGrpcServer(
        ServerBuilder.forPort(port),
        service,
        new VoteTallyCredentialInterceptor(serviceToken),
        shutdownGrace);
  }
}
