package ec.gob.sumak.budget.adapter.in;

import ec.gob.sumak.budget.adapter.BudgetTelemetry;
import ec.gob.sumak.budget.application.AddBudgetLineService;
import ec.gob.sumak.budget.application.AddBudgetProgramService;
import ec.gob.sumak.budget.application.AddFundingSourceService;
import ec.gob.sumak.budget.application.AuthorizeBudgetAccessService;
import ec.gob.sumak.budget.application.CloseFiscalYearService;
import ec.gob.sumak.budget.application.CreateBudgetVersionService;
import ec.gob.sumak.budget.application.CreateFiscalYearService;
import ec.gob.sumak.budget.application.PublishBudgetVersionService;
import ec.gob.sumak.budget.application.PublishedBudgetsQueryService;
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
  BudgetGrpcService budgetGrpcService(
      AuthorizeBudgetAccessService access,
      CreateFiscalYearService createYear,
      CreateBudgetVersionService createVersion,
      AddFundingSourceService addSource,
      AddBudgetProgramService addProgram,
      AddBudgetLineService addLine,
      PublishBudgetVersionService publish,
      CloseFiscalYearService close,
      PublishedBudgetsQueryService budgets,
      BudgetTelemetry telemetry) {
    return new BudgetGrpcService(
        access,
        createYear,
        createVersion,
        addSource,
        addProgram,
        addLine,
        publish,
        close,
        budgets,
        telemetry);
  }

  @Bean
  @ConditionalOnProperty(
      name = "sumak.budget.grpc.enabled",
      havingValue = "true",
      matchIfMissing = true)
  BudgetGrpcServer budgetGrpcServer(
      BudgetGrpcService service,
      @Value("${sumak.budget.grpc.port:9090}") int port,
      @Value("${sumak.budget.grpc.shutdown-grace:PT10S}") Duration shutdownGrace) {
    return new BudgetGrpcServer(ServerBuilder.forPort(port), service, shutdownGrace);
  }
}
