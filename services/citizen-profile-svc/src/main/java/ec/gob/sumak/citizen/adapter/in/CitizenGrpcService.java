package ec.gob.sumak.citizen.adapter.in;

import com.google.protobuf.Any;
import com.google.rpc.ErrorInfo;
import ec.gob.sumak.citizen.adapter.CitizenTelemetry;
import ec.gob.sumak.citizen.application.ProfileNotFoundException;
import ec.gob.sumak.citizen.application.ProfileQueryService;
import ec.gob.sumak.citizen.application.ProfileUnavailableException;
import ec.gob.sumak.contracts.citizen.v1.CitizenProfileServiceGrpc;
import ec.gob.sumak.contracts.citizen.v1.MyProfileRequest;
import ec.gob.sumak.contracts.citizen.v1.MyProfileResponse;
import ec.gob.sumak.logging.CorrelationId;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.protobuf.StatusProto;
import io.grpc.stub.StreamObserver;
import io.opentelemetry.api.trace.SpanKind;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Inbound adapter of {@code sumak.citizen.v1.CitizenProfileService}. Only fixed reason codes leave
 * the service: exception messages and references are never echoed.
 */
public final class CitizenGrpcService
    extends CitizenProfileServiceGrpc.CitizenProfileServiceImplBase {
  private static final Logger LOG = LoggerFactory.getLogger(CitizenGrpcService.class);
  private static final String SERVICE = "sumak.citizen.v1.CitizenProfileService";
  static final String DOMAIN = "citizen.sumak";

  private final ProfileQueryService profiles;
  private final CitizenTelemetry telemetry;

  public CitizenGrpcService(ProfileQueryService profiles, CitizenTelemetry telemetry) {
    this.profiles = profiles;
    this.telemetry = telemetry;
  }

  @Override
  public void myProfile(MyProfileRequest request, StreamObserver<MyProfileResponse> observer) {
    String operation = "my_profile";
    long started = System.nanoTime();
    try (var correlation =
        CorrelationId.open(ServiceCredentialInterceptor.INBOUND_CORRELATION_ID.get())) {
      var span =
          telemetry.start(
              SERVICE + "/MyProfile",
              SpanKind.SERVER,
              ServiceCredentialInterceptor.TRACE_HEADERS.get());
      span.setAttribute("rpc.system", "grpc");
      span.setAttribute("rpc.service", SERVICE);
      span.setAttribute("rpc.method", "MyProfile");
      StatusRuntimeException failure = null;
      MyProfileResponse response = null;
      try (var current = span.makeCurrent();
          var mdc = telemetry.mdc(span)) {
        LOG.atDebug().addKeyValue("operation", operation).log("gRPC call started");
        try {
          var profile = profiles.myProfile(parse(request.getAccountRef()));
          response =
              MyProfileResponse.newBuilder()
                  .setProfileRef(profile.id().toString())
                  .setAccountRef(profile.accountRef().toString())
                  .setStatus(profile.status().name())
                  .setLanguage(profile.language())
                  .setVersion(profile.rowVersion())
                  .build();
          LOG.atInfo()
              .addKeyValue("operation", operation)
              .addKeyValue("duration_ms", millisSince(started))
              .log("gRPC call completed");
          span.setAttribute("rpc.grpc.status_code", 0L);
        } catch (RuntimeException error) {
          failure = toStatus(error);
          span.setAttribute("rpc.grpc.status_code", (long) failure.getStatus().getCode().value());
          if (failure.getStatus().getCode() == Status.Code.INTERNAL) {
            CitizenTelemetry.fail(span, error);
            LOG.atError()
                .addKeyValue("operation", operation)
                .addKeyValue("error_code", "INTERNAL")
                .addKeyValue("duration_ms", millisSince(started))
                .log("gRPC call failed: {}", error.getClass().getName());
          } else {
            LOG.atWarn()
                .addKeyValue("operation", operation)
                .addKeyValue("error_code", failure.getStatus().getCode().name())
                .addKeyValue("duration_ms", millisSince(started))
                .log("gRPC call rejected");
          }
        }
      } finally {
        span.end();
      }
      // Reply after the span ended so the caller never observes an unfinished server span.
      if (failure != null) {
        observer.onError(failure);
      } else {
        observer.onNext(response);
        observer.onCompleted();
      }
    }
  }

  private static UUID parse(String accountRef) {
    try {
      return UUID.fromString(accountRef);
    } catch (IllegalArgumentException invalid) {
      throw new IllegalArgumentException("account_ref must be a UUID");
    }
  }

  static StatusRuntimeException toStatus(RuntimeException failure) {
    return switch (failure) {
      case ProfileNotFoundException missing -> status(Status.Code.NOT_FOUND, "PROFILE_NOT_FOUND");
      case ProfileUnavailableException unavailable ->
          status(Status.Code.UNAVAILABLE, "STORE_UNAVAILABLE");
      case IllegalArgumentException invalid ->
          status(Status.Code.INVALID_ARGUMENT, "INVALID_REQUEST");
      default -> status(Status.Code.INTERNAL, "INTERNAL");
    };
  }

  static StatusRuntimeException status(Status.Code code, String reason) {
    var info = ErrorInfo.newBuilder().setDomain(DOMAIN).setReason(reason).build();
    return StatusProto.toStatusRuntimeException(
        com.google.rpc.Status.newBuilder()
            .setCode(code.value())
            .setMessage(reason)
            .addDetails(Any.pack(info))
            .build());
  }

  private static long millisSince(long startedNanos) {
    return (System.nanoTime() - startedNanos) / 1_000_000;
  }
}
