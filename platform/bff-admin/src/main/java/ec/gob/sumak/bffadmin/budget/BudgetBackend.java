package ec.gob.sumak.bffadmin.budget;

import com.google.common.util.concurrent.ListenableFuture;
import ec.gob.sumak.bffadmin.backend.CallContext;
import ec.gob.sumak.bffadmin.backend.GrpcClient;
import ec.gob.sumak.bffadmin.backend.ResilientCalls;
import ec.gob.sumak.contracts.budget.v1.AddBudgetLineRequest;
import ec.gob.sumak.contracts.budget.v1.AddBudgetProgramRequest;
import ec.gob.sumak.contracts.budget.v1.AddFundingSourceRequest;
import ec.gob.sumak.contracts.budget.v1.BudgetServiceGrpc;
import ec.gob.sumak.contracts.budget.v1.BudgetServiceGrpc.BudgetServiceFutureStub;
import ec.gob.sumak.contracts.budget.v1.CloseFiscalYearRequest;
import ec.gob.sumak.contracts.budget.v1.CommandResponse;
import ec.gob.sumak.contracts.budget.v1.CreateBudgetVersionRequest;
import ec.gob.sumak.contracts.budget.v1.CreateFiscalYearRequest;
import ec.gob.sumak.contracts.budget.v1.PublishBudgetVersionRequest;
import ec.gob.sumak.contracts.budget.v1.PublishedBudgetsRequest;
import ec.gob.sumak.contracts.budget.v1.PublishedBudgetsResponse;
import ec.gob.sumak.contracts.budget.v1.RequestContext;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import io.opentelemetry.api.OpenTelemetry;
import java.time.Duration;
import java.util.function.BiFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

/**
 * Client of {@code sumak.budget.v1.BudgetService}. budget-svc authorizes every action with the
 * roles of the forwarded caller token, so no service token exists here. Every command carries a
 * client {@code command_id} that budget-svc deduplicates per account, which is why commands share
 * the circuit breaker and the single retry on {@code UNAVAILABLE} with the reads.
 */
public final class BudgetBackend implements AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(BudgetBackend.class);

  private final GrpcClient client;
  private final ResilientCalls resilience;

  BudgetBackend(
      String target,
      Duration queryDeadline,
      Duration commandDeadline,
      OpenTelemetry telemetry,
      ResilienceTelemetry resilienceTelemetry) {
    this.client = new GrpcClient("budget", target, queryDeadline, commandDeadline, telemetry);
    this.resilience = new ResilientCalls("budget", resilienceTelemetry);
    LOG.atInfo().addKeyValue("operation", "configure_budget_backend").log("budget backend ready");
  }

  public Mono<CommandResponse> createFiscalYear(
      CallContext caller, CreateFiscalYearRequest.Builder request) {
    return call(
        true,
        "CREATE_FISCAL_YEAR",
        caller,
        (stub, context) -> stub.createFiscalYear(request.setContext(context).build()));
  }

  public Mono<CommandResponse> createBudgetVersion(
      CallContext caller, CreateBudgetVersionRequest.Builder request) {
    return call(
        true,
        "CREATE_BUDGET_VERSION",
        caller,
        (stub, context) -> stub.createBudgetVersion(request.setContext(context).build()));
  }

  public Mono<CommandResponse> addFundingSource(
      CallContext caller, AddFundingSourceRequest.Builder request) {
    return call(
        true,
        "ADD_FUNDING_SOURCE",
        caller,
        (stub, context) -> stub.addFundingSource(request.setContext(context).build()));
  }

  public Mono<CommandResponse> addBudgetProgram(
      CallContext caller, AddBudgetProgramRequest.Builder request) {
    return call(
        true,
        "ADD_BUDGET_PROGRAM",
        caller,
        (stub, context) -> stub.addBudgetProgram(request.setContext(context).build()));
  }

  public Mono<CommandResponse> addBudgetLine(
      CallContext caller, AddBudgetLineRequest.Builder request) {
    return call(
        true,
        "ADD_BUDGET_LINE",
        caller,
        (stub, context) -> stub.addBudgetLine(request.setContext(context).build()));
  }

  public Mono<CommandResponse> publishBudgetVersion(
      CallContext caller, PublishBudgetVersionRequest.Builder request) {
    return call(
        true,
        "PUBLISH_BUDGET_VERSION",
        caller,
        (stub, context) -> stub.publishBudgetVersion(request.setContext(context).build()));
  }

  public Mono<CommandResponse> closeFiscalYear(
      CallContext caller, CloseFiscalYearRequest.Builder request) {
    return call(
        true,
        "CLOSE_FISCAL_YEAR",
        caller,
        (stub, context) -> stub.closeFiscalYear(request.setContext(context).build()));
  }

  public Mono<PublishedBudgetsResponse> publishedBudgets(
      CallContext caller, PublishedBudgetsRequest.Builder request) {
    return call(
        false,
        "PUBLISHED_BUDGETS",
        caller,
        (stub, context) -> stub.publishedBudgets(request.setContext(context).build()));
  }

  private <T> Mono<T> call(
      boolean command,
      String operation,
      CallContext caller,
      BiFunction<BudgetServiceFutureStub, RequestContext, ListenableFuture<T>> invocation) {
    var context = RequestContext.newBuilder().setRequestId(caller.requestId()).build();
    return resilience.idempotent(
        caller,
        () ->
            command
                ? client.command(
                    operation,
                    caller,
                    BudgetServiceGrpc::newFutureStub,
                    stub -> invocation.apply(stub, context))
                : client.query(
                    operation,
                    caller,
                    BudgetServiceGrpc::newFutureStub,
                    stub -> invocation.apply(stub, context)));
  }

  @Override
  public void close() {
    client.close();
  }
}
