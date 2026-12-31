package ec.gob.sumak.voteeligibility.adapter.in;

import ec.gob.sumak.voteeligibility.adapter.VoteEligibilityTelemetry;
import ec.gob.sumak.voteeligibility.application.CreateVoteProcessService;
import ec.gob.sumak.voteeligibility.application.ManageVoteProcessService;
import ec.gob.sumak.voteeligibility.application.OpenVoteProcessService;
import ec.gob.sumak.voteeligibility.application.VoteProcessQueryService;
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
  VoteProcessAdminGrpcService voteProcessAdminGrpcService(
      CreateVoteProcessService creation,
      OpenVoteProcessService opening,
      ManageVoteProcessService management,
      VoteProcessQueryService queries,
      VoteEligibilityTelemetry telemetry) {
    return new VoteProcessAdminGrpcService(creation, opening, management, queries, telemetry);
  }

  @Bean
  @ConditionalOnProperty(
      name = "sumak.vote-eligibility.grpc.enabled",
      havingValue = "true",
      matchIfMissing = true)
  VoteEligibilityGrpcServer voteEligibilityGrpcServer(
      VoteProcessAdminGrpcService service,
      @Value("${sumak.vote-eligibility.grpc.port:9090}") int port,
      @Value("${sumak.vote-eligibility.grpc.shutdown-grace:PT10S}") Duration shutdownGrace,
      @Value("${sumak.vote-eligibility.grpc.service-token:}") String serviceToken) {
    if (serviceToken.isBlank()) {
      LOG.atWarn()
          .addKeyValue("operation", "grpc_server_config")
          .addKeyValue("error_code", "SERVICE_TOKEN_MISSING")
          .log("No service credential configured: every gRPC call will be refused");
    }
    return new VoteEligibilityGrpcServer(
        ServerBuilder.forPort(port),
        service,
        new VoteEligibilityCredentialInterceptor(serviceToken),
        shutdownGrace);
  }
}
