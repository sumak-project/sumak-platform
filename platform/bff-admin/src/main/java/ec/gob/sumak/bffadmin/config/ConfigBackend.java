package ec.gob.sumak.bffadmin.config;

import com.google.common.util.concurrent.ListenableFuture;
import ec.gob.sumak.bffadmin.backend.CallContext;
import ec.gob.sumak.bffadmin.backend.GrpcClient;
import ec.gob.sumak.contracts.config.v1.AgeThresholdsRequest;
import ec.gob.sumak.contracts.config.v1.AgeThresholdsResponse;
import ec.gob.sumak.contracts.config.v1.ConfigServiceGrpc;
import ec.gob.sumak.contracts.config.v1.ConfigServiceGrpc.ConfigServiceFutureStub;
import ec.gob.sumak.contracts.config.v1.ConfigurationRequest;
import ec.gob.sumak.contracts.config.v1.ConfigurationResponse;
import ec.gob.sumak.contracts.config.v1.FeatureAvailabilityRequest;
import ec.gob.sumak.contracts.config.v1.FeatureAvailabilityResponse;
import ec.gob.sumak.contracts.config.v1.RequestContext;
import ec.gob.sumak.contracts.config.v1.UpdateAgeThresholdsRequest;
import ec.gob.sumak.contracts.config.v1.UpdateAgeThresholdsResponse;
import io.opentelemetry.api.OpenTelemetry;
import java.time.Duration;
import java.util.function.BiFunction;
import reactor.core.publisher.Mono;

/**
 * Client of {@code sumak.config.v1.ConfigService}. config-svc authorizes every action. The request
 * context of each message is set here.
 */
public final class ConfigBackend implements AutoCloseable {
  private final GrpcClient client;

  ConfigBackend(String target, Duration queryDeadline, Duration commandDeadline) {
    this(target, queryDeadline, commandDeadline, OpenTelemetry.noop());
  }

  ConfigBackend(
      String target, Duration queryDeadline, Duration commandDeadline, OpenTelemetry telemetry) {
    this.client = new GrpcClient("config", target, queryDeadline, commandDeadline, telemetry);
  }

  public Mono<ConfigurationResponse> configuration(
      CallContext caller, ConfigurationRequest.Builder request) {
    return query(
        "CONFIGURATION",
        caller,
        (stub, context) -> stub.configuration(request.setContext(context).build()));
  }

  public Mono<AgeThresholdsResponse> ageThresholds(
      CallContext caller, AgeThresholdsRequest.Builder request) {
    return query(
        "AGE_THRESHOLDS",
        caller,
        (stub, context) -> stub.ageThresholds(request.setContext(context).build()));
  }

  public Mono<FeatureAvailabilityResponse> featureAvailability(CallContext caller) {
    return query(
        "FEATURE_AVAILABILITY",
        caller,
        (stub, context) ->
            stub.featureAvailability(
                FeatureAvailabilityRequest.newBuilder().setContext(context).build()));
  }

  public Mono<UpdateAgeThresholdsResponse> updateAgeThresholds(
      CallContext caller, UpdateAgeThresholdsRequest.Builder request) {
    return command(
        "UPDATE_AGE_THRESHOLDS",
        caller,
        (stub, context) -> stub.updateAgeThresholds(request.setContext(context).build()));
  }

  private <T> Mono<T> query(
      String operation,
      CallContext caller,
      BiFunction<ConfigServiceFutureStub, RequestContext, ListenableFuture<T>> invocation) {
    return client.query(
        operation,
        caller,
        ConfigServiceGrpc::newFutureStub,
        stub -> invocation.apply(stub, context(caller)));
  }

  private <T> Mono<T> command(
      String operation,
      CallContext caller,
      BiFunction<ConfigServiceFutureStub, RequestContext, ListenableFuture<T>> invocation) {
    return client.command(
        operation,
        caller,
        ConfigServiceGrpc::newFutureStub,
        stub -> invocation.apply(stub, context(caller)));
  }

  private static RequestContext context(CallContext caller) {
    return RequestContext.newBuilder().setRequestId(caller.requestId()).build();
  }

  @Override
  public void close() {
    client.close();
  }
}
