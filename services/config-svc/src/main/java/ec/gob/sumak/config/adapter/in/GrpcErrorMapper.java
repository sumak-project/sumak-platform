package ec.gob.sumak.config.adapter.in;

import com.google.protobuf.Any;
import com.google.rpc.ErrorInfo;
import ec.gob.sumak.config.application.AgeThresholdUpdateRejectedException;
import ec.gob.sumak.config.application.AgeThresholdsUnavailableException;
import ec.gob.sumak.config.application.InvalidAgeThresholdsException;
import ec.gob.sumak.config.application.port.CallerAuthorityUnavailableException;
import ec.gob.sumak.config.application.port.CallerRejectedException;
import ec.gob.sumak.config.application.port.IdempotencyConflictException;
import ec.gob.sumak.config.application.port.StaleConfigurationVersionException;
import ec.gob.sumak.config.application.port.UnknownConfigurationParameterException;
import io.grpc.Status.Code;
import io.grpc.StatusRuntimeException;
import io.grpc.protobuf.StatusProto;
import java.sql.SQLException;

/**
 * Converts a failure into a status with a sanitized {@code ErrorInfo}. Only fixed values leave the
 * service: exception messages may carry identifiers or stored values.
 */
final class GrpcErrorMapper {
  static final String DOMAIN = "config.sumak";

  private GrpcErrorMapper() {}

  static StatusRuntimeException toStatus(RuntimeException failure) {
    return switch (failure) {
      case CallerRejectedException rejected ->
          rejected.reason() == CallerRejectedException.Reason.UNAUTHENTICATED
              ? status(Code.UNAUTHENTICATED, "UNAUTHENTICATED")
              : status(Code.PERMISSION_DENIED, "AUTHORIZATION_DENIED");
      case CallerAuthorityUnavailableException unavailable ->
          status(Code.UNAVAILABLE, "AUTHORIZATION_UNAVAILABLE");
      case AgeThresholdsUnavailableException missing ->
          status(Code.NOT_FOUND, "AGE_THRESHOLDS_NOT_FOUND");
      case RuleNotFoundException missing -> status(Code.NOT_FOUND, "RULE_NOT_FOUND");
      case UnknownConfigurationParameterException unknown ->
          status(Code.NOT_FOUND, "PARAMETER_NOT_FOUND");
      case InvalidAgeThresholdsException invalid ->
          status(Code.FAILED_PRECONDITION, "INVALID_STORED_RULE");
      case UnrepresentableValueException invalid ->
          status(Code.FAILED_PRECONDITION, "UNREPRESENTABLE_VALUE");
      case AgeThresholdUpdateRejectedException rejected ->
          status(
              rejected.reason() == AgeThresholdUpdateRejectedException.Reason.BOUNDS_NOT_CONFIGURED
                  ? Code.FAILED_PRECONDITION
                  : Code.INVALID_ARGUMENT,
              rejected.reason().name());
      case StaleConfigurationVersionException stale -> status(Code.ABORTED, "VERSION_CONFLICT");
      case IdempotencyConflictException conflict ->
          status(Code.FAILED_PRECONDITION, "IDEMPOTENCY_CONFLICT");
      case IllegalArgumentException invalid -> status(Code.INVALID_ARGUMENT, "INVALID_REQUEST");
      case IllegalStateException state when state.getCause() instanceof SQLException ->
          status(Code.UNAVAILABLE, "STORE_UNAVAILABLE");
      default -> status(Code.INTERNAL, "INTERNAL");
    };
  }

  static StatusRuntimeException status(Code code, String reason) {
    var info = ErrorInfo.newBuilder().setDomain(DOMAIN).setReason(reason).build();
    return StatusProto.toStatusRuntimeException(
        com.google.rpc.Status.newBuilder()
            .setCode(code.value())
            .setMessage(reason)
            .addDetails(Any.pack(info))
            .build());
  }
}
