package ec.gob.sumak.bffadmin.voting;

import ec.gob.sumak.bffadmin.identity.IdentityBackend;
import ec.gob.sumak.observability.SumakObservability;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import io.opentelemetry.api.OpenTelemetry;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class VotingBackendConfiguration {

  @Bean
  VotingBackend votingBackend(
      @Value("${sumak.bff-admin.voting.grpc.target}") String target,
      @Value("${sumak.bff-admin.voting.grpc.service-token:}") String serviceToken,
      @Value("${sumak.bff-admin.voting.grpc.query-deadline}") Duration queryDeadline,
      @Value("${sumak.bff-admin.voting.grpc.command-deadline}") Duration commandDeadline,
      OpenTelemetry telemetry,
      SumakObservability observability) {
    return new VotingBackend(
        target,
        serviceToken,
        queryDeadline,
        commandDeadline,
        telemetry,
        ResilienceTelemetry.of(observability));
  }

  @Bean
  VotingAdminGate votingAdminGate(IdentityBackend identity) {
    return new VotingAdminGate(identity);
  }
}
