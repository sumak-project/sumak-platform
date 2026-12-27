package ec.gob.sumak.bffadmin.budget;

import ec.gob.sumak.observability.SumakObservability;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import io.opentelemetry.api.OpenTelemetry;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class BudgetBackendConfiguration {

  @Bean
  BudgetBackend budgetBackend(
      @Value("${sumak.bff-admin.budget.grpc.target}") String target,
      @Value("${sumak.bff-admin.budget.grpc.query-deadline}") Duration queryDeadline,
      @Value("${sumak.bff-admin.budget.grpc.command-deadline}") Duration commandDeadline,
      OpenTelemetry telemetry,
      SumakObservability observability) {
    return new BudgetBackend(
        target, queryDeadline, commandDeadline, telemetry, ResilienceTelemetry.of(observability));
  }
}
