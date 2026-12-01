package ec.gob.sumak.config.adapter.in;

import ec.gob.sumak.config.application.AgeThresholdQueryService;
import ec.gob.sumak.config.application.AuthorizeConfigAccessService;
import ec.gob.sumak.config.application.ConfigurationQueryService;
import ec.gob.sumak.config.application.UpdateAgeThresholdsService;
import ec.gob.sumak.contracts.config.v1.AgeThresholdsRequest;
import ec.gob.sumak.contracts.config.v1.AgeThresholdsResponse;
import ec.gob.sumak.contracts.config.v1.ConfigServiceGrpc;
import ec.gob.sumak.contracts.config.v1.ConfigurationRequest;
import ec.gob.sumak.contracts.config.v1.ConfigurationResponse;
import ec.gob.sumak.contracts.config.v1.FeatureAvailabilityRequest;
import ec.gob.sumak.contracts.config.v1.FeatureAvailabilityResponse;
import ec.gob.sumak.contracts.config.v1.GetEffectiveRuleRequest;
import ec.gob.sumak.contracts.config.v1.GetEffectiveRuleResponse;
import ec.gob.sumak.contracts.config.v1.UpdateAgeThresholdsRequest;
import ec.gob.sumak.contracts.config.v1.UpdateAgeThresholdsResponse;
import io.grpc.Context;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Inbound adapter of {@code sumak.config.v1.ConfigService}. Every call is authorized here with the
 * caller's access token, whatever a gateway or BFF already checked.
 */
public final class ConfigGrpcService extends ConfigServiceGrpc.ConfigServiceImplBase {
  private static final Logger LOG = LoggerFactory.getLogger(ConfigGrpcService.class);

  private final AuthorizeConfigAccessService access;
  private final ConfigurationQueryService configuration;
  private final AgeThresholdQueryService ageThresholds;
  private final UpdateAgeThresholdsService ageThresholdUpdates;

  public ConfigGrpcService(
      AuthorizeConfigAccessService access,
      ConfigurationQueryService configuration,
      AgeThresholdQueryService ageThresholds,
      UpdateAgeThresholdsService ageThresholdUpdates) {
    this.ageThresholdUpdates = ageThresholdUpdates;
    this.access = access;
    this.configuration = configuration;
    this.ageThresholds = ageThresholds;
  }

  @Override
  public void configuration(
      ConfigurationRequest request, StreamObserver<ConfigurationResponse> observer) {
    handle(
        observer,
        access::requireRead,
        () ->
            ConfigMessageMapper.configuration(
                configuration.configuration(
                    request.getKeysList(),
                    request.hasAsOf() ? ConfigMessageMapper.instant(request.getAsOf()) : null)));
  }

  @Override
  public void ageThresholds(
      AgeThresholdsRequest request, StreamObserver<AgeThresholdsResponse> observer) {
    handle(
        observer,
        access::requireRead,
        () ->
            ConfigMessageMapper.ageThresholds(
                ageThresholds.ageThresholds(
                    request.hasAsOf() ? ConfigMessageMapper.instant(request.getAsOf()) : null)));
  }

  @Override
  public void getEffectiveRule(
      GetEffectiveRuleRequest request, StreamObserver<GetEffectiveRuleResponse> observer) {
    handle(
        observer,
        access::requireRead,
        () -> {
          if (!request.hasAsOf()) {
            throw new IllegalArgumentException("as_of is required");
          }
          return ConfigMessageMapper.effectiveRule(
              configuration
                  .effectiveRule(
                      request.getRuleCode(), ConfigMessageMapper.instant(request.getAsOf()))
                  .orElseThrow(RuleNotFoundException::new));
        });
  }

  /** Only an authorized account reaches the use case, which records it as responsible. */
  @Override
  public void updateAgeThresholds(
      UpdateAgeThresholdsRequest request, StreamObserver<UpdateAgeThresholdsResponse> observer) {
    var actor = new AtomicReference<UUID>();
    handle(
        observer,
        token -> actor.set(access.requireAgeThresholdUpdate(token)),
        () ->
            ConfigMessageMapper.update(
                ageThresholdUpdates.update(ConfigMessageMapper.command(request, actor.get()))));
  }

  /** No source of feature availability is defined yet, so none is reported. */
  @Override
  public void featureAvailability(
      FeatureAvailabilityRequest request, StreamObserver<FeatureAvailabilityResponse> observer) {
    handle(
        observer,
        access::requireRead,
        () -> {
          throw GrpcErrorMapper.status(Status.Code.UNIMPLEMENTED, "NOT_IMPLEMENTED");
        });
  }

  private <T> void handle(
      StreamObserver<T> observer, Consumer<String> authorization, Supplier<T> call) {
    T response;
    try {
      requireLiveCall();
      authorization.accept(BearerTokenInterceptor.ACCESS_TOKEN.get());
      // Authorization can consume the budget; no work starts after it ran out.
      requireLiveCall();
      response = call.get();
    } catch (StatusRuntimeException ended) {
      fail(observer, ended);
      return;
    } catch (RuntimeException failure) {
      var status = GrpcErrorMapper.toStatus(failure);
      if (status.getStatus().getCode() == Status.Code.INTERNAL) {
        LOG.error("gRPC call failed: {}", failure.getClass().getName());
      }
      fail(observer, status);
      return;
    }
    if (!isCancelled(observer)) {
      observer.onNext(response);
      observer.onCompleted();
    }
  }

  private static void requireLiveCall() {
    var context = Context.current();
    if (context.isCancelled()) {
      var deadline = context.getDeadline();
      throw (deadline != null && deadline.isExpired() ? Status.DEADLINE_EXCEEDED : Status.CANCELLED)
          .asRuntimeException();
    }
  }

  private static void fail(StreamObserver<?> observer, StatusRuntimeException status) {
    if (!isCancelled(observer)) {
      observer.onError(status);
    }
  }

  private static boolean isCancelled(StreamObserver<?> observer) {
    return observer instanceof ServerCallStreamObserver<?> server && server.isCancelled();
  }
}
