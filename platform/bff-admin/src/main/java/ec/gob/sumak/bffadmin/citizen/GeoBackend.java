package ec.gob.sumak.bffadmin.citizen;

import com.google.common.util.concurrent.ListenableFuture;
import ec.gob.sumak.bffadmin.ApiError;
import ec.gob.sumak.bffadmin.backend.CallContext;
import ec.gob.sumak.bffadmin.backend.GrpcClient;
import ec.gob.sumak.bffadmin.backend.ResilientCalls;
import ec.gob.sumak.contracts.geo.v1.GeoServiceGrpc;
import ec.gob.sumak.contracts.geo.v1.GeoServiceGrpc.GeoServiceFutureStub;
import ec.gob.sumak.contracts.geo.v1.ListParishesRequest;
import ec.gob.sumak.contracts.geo.v1.ListParishesResponse;
import ec.gob.sumak.contracts.geo.v1.RequestContext;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import io.opentelemetry.api.OpenTelemetry;
import java.time.Duration;
import java.util.function.BiFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

/**
 * Client of {@code sumak.geo.v1.GeoService}, authenticated with a service token. Without it no
 * channel is opened and the operation answers {@code UNAVAILABLE}.
 */
public final class GeoBackend implements AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(GeoBackend.class);

  private final GrpcClient client;
  private final ResilientCalls resilience;

  GeoBackend(
      String target,
      String serviceToken,
      Duration queryDeadline,
      Duration commandDeadline,
      OpenTelemetry telemetry,
      ResilienceTelemetry resilienceTelemetry) {
    if (serviceToken == null || serviceToken.isBlank()) {
      this.client = null;
      LOG.atWarn()
          .addKeyValue("operation", "configure_geo_backend")
          .log("geo service token not configured; its operations are unavailable");
    } else {
      this.client =
          new GrpcClient(
              "geo", target, queryDeadline, commandDeadline, telemetry, serviceToken.strip());
    }
    this.resilience = new ResilientCalls("geo", resilienceTelemetry);
  }

  public Mono<ListParishesResponse> parishes(
      CallContext caller, ListParishesRequest.Builder request) {
    return call(
        false,
        "LIST_PARISHES",
        caller,
        (stub, context) -> stub.listParishes(request.setContext(context).build()));
  }

  private <T> Mono<T> call(
      boolean command,
      String operation,
      CallContext caller,
      BiFunction<GeoServiceFutureStub, RequestContext, ListenableFuture<T>> invocation) {
    if (client == null) {
      LOG.atWarn()
          .addKeyValue("operation", operation)
          .addKeyValue("correlation_id", caller.correlationId())
          .addKeyValue("error_code", ApiError.Code.UNAVAILABLE.name())
          .log("geo backend not configured");
      return Mono.error(new ApiError(ApiError.Code.UNAVAILABLE));
    }
    var context = RequestContext.newBuilder().setRequestId(caller.requestId()).build();
    return resilience.idempotent(
        caller,
        () ->
            command
                ? client.command(
                    operation,
                    caller,
                    GeoServiceGrpc::newFutureStub,
                    stub -> invocation.apply(stub, context))
                : client.query(
                    operation,
                    caller,
                    GeoServiceGrpc::newFutureStub,
                    stub -> invocation.apply(stub, context)));
  }

  @Override
  public void close() {
    if (client != null) {
      client.close();
    }
  }
}
