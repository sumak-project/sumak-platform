package ec.gob.sumak.bffadmin.works;

import com.google.common.util.concurrent.ListenableFuture;
import ec.gob.sumak.bffadmin.backend.CallContext;
import ec.gob.sumak.bffadmin.backend.GrpcClient;
import ec.gob.sumak.bffadmin.backend.ResilientCalls;
import ec.gob.sumak.contracts.works.v1.CreateWorkRequest;
import ec.gob.sumak.contracts.works.v1.PublishWorkRequest;
import ec.gob.sumak.contracts.works.v1.PublishWorkResponse;
import ec.gob.sumak.contracts.works.v1.RegisterPaymentVoucherRequest;
import ec.gob.sumak.contracts.works.v1.RegisterPaymentVoucherResponse;
import ec.gob.sumak.contracts.works.v1.RequestContext;
import ec.gob.sumak.contracts.works.v1.UpdateWorkProgressRequest;
import ec.gob.sumak.contracts.works.v1.UpdateWorkRequest;
import ec.gob.sumak.contracts.works.v1.WorkChangeResponse;
import ec.gob.sumak.contracts.works.v1.WorksRequest;
import ec.gob.sumak.contracts.works.v1.WorksResponse;
import ec.gob.sumak.contracts.works.v1.WorksServiceGrpc;
import ec.gob.sumak.contracts.works.v1.WorksServiceGrpc.WorksServiceFutureStub;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import io.opentelemetry.api.OpenTelemetry;
import java.time.Duration;
import java.util.function.BiFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

/**
 * Client of {@code sumak.works.v1.WorksService}. works-svc authorizes every action with the roles
 * of the forwarded caller token, so no service token exists here. {@code PublishWork} is idempotent
 * by {@code command_id} and {@code RegisterPaymentVoucher} by {@code request_ref}, which is why
 * commands share the circuit breaker and the single retry on {@code UNAVAILABLE} with the reads.
 */
public final class WorksBackend implements AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(WorksBackend.class);

  private final GrpcClient client;
  private final ResilientCalls resilience;

  WorksBackend(
      String target,
      Duration queryDeadline,
      Duration commandDeadline,
      OpenTelemetry telemetry,
      ResilienceTelemetry resilienceTelemetry) {
    this.client = new GrpcClient("works", target, queryDeadline, commandDeadline, telemetry);
    this.resilience = new ResilientCalls("works", resilienceTelemetry);
    LOG.atInfo().addKeyValue("operation", "configure_works_backend").log("works backend ready");
  }

  public Mono<PublishWorkResponse> publishWork(
      CallContext caller, PublishWorkRequest.Builder request) {
    return call(
        true,
        "PUBLISH_WORK",
        caller,
        (stub, context) -> stub.publishWork(request.setContext(context).build()));
  }

  public Mono<RegisterPaymentVoucherResponse> registerPaymentVoucher(
      CallContext caller, RegisterPaymentVoucherRequest.Builder request) {
    return call(
        true,
        "REGISTER_PAYMENT_VOUCHER",
        caller,
        (stub, context) -> stub.registerPaymentVoucher(request.setContext(context).build()));
  }

  public Mono<WorkChangeResponse> createWork(
      CallContext caller, CreateWorkRequest.Builder request) {
    return call(
        true,
        "CREATE_WORK",
        caller,
        (stub, context) -> stub.createWork(request.setContext(context).build()));
  }

  public Mono<WorkChangeResponse> updateWork(
      CallContext caller, UpdateWorkRequest.Builder request) {
    return call(
        true,
        "UPDATE_WORK",
        caller,
        (stub, context) -> stub.updateWork(request.setContext(context).build()));
  }

  public Mono<WorkChangeResponse> updateWorkProgress(
      CallContext caller, UpdateWorkProgressRequest.Builder request) {
    return call(
        true,
        "UPDATE_WORK_PROGRESS",
        caller,
        (stub, context) -> stub.updateWorkProgress(request.setContext(context).build()));
  }

  public Mono<WorksResponse> publicWorks(CallContext caller, WorksRequest.Builder request) {
    return call(
        false,
        "PUBLIC_WORKS",
        caller,
        (stub, context) -> stub.publicWorks(request.setContext(context).build()));
  }

  public Mono<WorksResponse> works(CallContext caller, WorksRequest.Builder request) {
    return call(
        false, "WORKS", caller, (stub, context) -> stub.works(request.setContext(context).build()));
  }

  private <T> Mono<T> call(
      boolean command,
      String operation,
      CallContext caller,
      BiFunction<WorksServiceFutureStub, RequestContext, ListenableFuture<T>> invocation) {
    var context = RequestContext.newBuilder().setRequestId(caller.requestId()).build();
    return resilience.idempotent(
        caller,
        () ->
            command
                ? client.command(
                    operation,
                    caller,
                    WorksServiceGrpc::newFutureStub,
                    stub -> invocation.apply(stub, context))
                : client.query(
                    operation,
                    caller,
                    WorksServiceGrpc::newFutureStub,
                    stub -> invocation.apply(stub, context)));
  }

  @Override
  public void close() {
    client.close();
  }
}
