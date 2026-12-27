package ec.gob.sumak.config.adapter.in;

import ec.gob.sumak.config.adapter.ConfigTelemetry;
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
import ec.gob.sumak.logging.CorrelationId;
import ec.gob.sumak.support.BearerTokenInterceptor;
import io.grpc.Context;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import io.opentelemetry.api.trace.SpanKind;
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
  private final ConfigTelemetry telemetry;

  public ConfigGrpcService(
      AuthorizeConfigAccessService access,
      ConfigurationQueryService configuration,
      AgeThresholdQueryService ageThresholds,
      UpdateAgeThresholdsService ageThresholdUpdates) {
    this(access, configuration, ageThresholds, ageThresholdUpdates, ConfigTelemetry.noop());
  }

  public ConfigGrpcService(
      AuthorizeConfigAccessService access,
      ConfigurationQueryService configuration,
      AgeThresholdQueryService ageThresholds,
      UpdateAgeThresholdsService ageThresholdUpdates,
      ConfigTelemetry telemetry) {
    this.telemetry = telemetry;
    this.ageThresholdUpdates = ageThresholdUpdates;
    this.access = access;
    this.configuration = configuration;
    this.ageThresholds = ageThresholds;
  }

  @Override
  public void configuration(
      ConfigurationRequest request, StreamObserver<ConfigurationResponse> observer) {
    handle(
        "configuration",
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
        "age_thresholds",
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
        "get_effective_rule",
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
        "update_age_thresholds",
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
        "feature_availability",
        observer,
        access::requireRead,
        () -> {
          throw GrpcErrorMapper.status(Status.Code.UNIMPLEMENTED, "NOT_IMPLEMENTED");
        });
  }

  /**
   * Opens the correlation scope of the call (the inbound {@code x-correlation-id} or a new one) and
   * closes it on every exit, so no id leaks to the next call of the executor thread.
   */
  private <T> void handle(
      String operation,
      StreamObserver<T> observer,
      Consumer<String> authorization,
      Supplier<T> call) {
    try (var scope = CorrelationId.open(BearerTokenInterceptor.INBOUND_CORRELATION_ID.get())) {
      // Started after the correlation scope so the span carries the correlation_id attribute.
      var span =
          telemetry.start(
              "sumak.config.v1.ConfigService/" + operation,
              SpanKind.SERVER,
              BearerTokenInterceptor.TRACE_HEADERS.get());
      span.setAttribute("rpc.system", "grpc");
      span.setAttribute("rpc.service", "sumak.config.v1.ConfigService");
      span.setAttribute("rpc.method", operation);
      Runnable reply;
      try (var current = span.makeCurrent();
          var mdc = telemetry.mdc(span)) {
        reply = handleTraced(operation, observer, authorization, call, span);
      } finally {
        span.end();
      }
      // The reply is sent only after the span ended: once the client sees the response, the
      // server span is already finished and exported (no race with the caller).
      reply.run();
    }
  }

  /** Runs the call inside the span and returns the reply to deliver once the span has ended. */
  private <T> Runnable handleTraced(
      String operation,
      StreamObserver<T> observer,
      Consumer<String> authorization,
      Supplier<T> call,
      io.opentelemetry.api.trace.Span span) {
    {
      long started = System.nanoTime();
      LOG.atDebug().addKeyValue("operation", operation).log("gRPC call started");
      T response;
      try {
        requireLiveCall();
        authorization.accept(BearerTokenInterceptor.ACCESS_TOKEN.get());
        // Authorization can consume the budget; no work starts after it ran out.
        requireLiveCall();
        response = call.get();
      } catch (StatusRuntimeException ended) {
        span.setAttribute("rpc.grpc.status_code", (long) ended.getStatus().getCode().value());
        logRejection(operation, ended, started);
        return () -> fail(observer, ended);
      } catch (RuntimeException failure) {
        var status = GrpcErrorMapper.toStatus(failure);
        span.setAttribute("rpc.grpc.status_code", (long) status.getStatus().getCode().value());
        if (status.getStatus().getCode() == Status.Code.INTERNAL) {
          ConfigTelemetry.fail(span, failure);
          LOG.atError()
              .addKeyValue("operation", operation)
              .addKeyValue("error_code", "INTERNAL")
              .addKeyValue("duration_ms", millisSince(started))
              .log("gRPC call failed: {}", failure.getClass().getName());
        } else {
          logRejection(operation, status, started);
        }
        return () -> fail(observer, status);
      }
      LOG.atInfo()
          .addKeyValue("operation", operation)
          .addKeyValue("duration_ms", millisSince(started))
          .log("gRPC call completed");
      span.setAttribute("rpc.grpc.status_code", 0L);
      return () -> {
        if (!isCancelled(observer)) {
          observer.onNext(response);
          observer.onCompleted();
        }
      };
    }
  }

  /** A handled refusal, not a service failure: it carries only the status code as its code. */
  private static void logRejection(String operation, StatusRuntimeException ended, long started) {
    LOG.atWarn()
        .addKeyValue("operation", operation)
        .addKeyValue("error_code", ended.getStatus().getCode().name())
        .addKeyValue("duration_ms", millisSince(started))
        .log("gRPC call rejected");
  }

  private static long millisSince(long startedNanos) {
    return (System.nanoTime() - startedNanos) / 1_000_000;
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
