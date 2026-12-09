package ec.gob.sumak.identity.infrastructure.grpc;

import com.google.protobuf.Any;
import com.google.rpc.ErrorInfo;
import ec.gob.sumak.identity.application.port.AuthenticationFailedException;
import ec.gob.sumak.identity.infrastructure.telemetry.IdentityErrorCode;
import ec.gob.sumak.identity.infrastructure.telemetry.ObservedIdentityOperationTelemetry;
import io.grpc.Status.Code;
import io.grpc.StatusRuntimeException;
import io.grpc.protobuf.StatusProto;

/**
 * Converts a failure into a status with a sanitized {@code ErrorInfo}. Only fixed values leave the
 * service: exception messages may carry identifiers.
 */
final class GrpcErrorMapper {
  static final String DOMAIN = "identity.sumak";

  private GrpcErrorMapper() {}

  static StatusRuntimeException toStatus(RuntimeException failure) {
    if (failure instanceof AuthenticationFailedException rejected) {
      return rejected.reason() == AuthenticationFailedException.Reason.PROVIDER_UNAVAILABLE
          ? status(Code.UNAVAILABLE, "AUTHENTICATION_UNAVAILABLE")
          : status(Code.UNAUTHENTICATED, "UNAUTHENTICATED");
    }
    IdentityErrorCode error = ObservedIdentityOperationTelemetry.classify(failure);
    return status(code(error), error.name());
  }

  static Code code(IdentityErrorCode error) {
    return switch (error) {
      case AUTHORIZATION_DENIED -> Code.PERMISSION_DENIED;
      case ACCOUNT_NOT_FOUND -> Code.NOT_FOUND;
      case INVALID_REQUEST -> Code.INVALID_ARGUMENT;
      case VERSION_CONFLICT -> Code.ABORTED;
      case IDENTITY_ALREADY_LINKED -> Code.ALREADY_EXISTS;
      case IDEMPOTENCY_CONFLICT, SUBJECT_NOT_PROVISIONED, INVALID_STATE -> Code.FAILED_PRECONDITION;
      case SESSION_TERMINATION_FAILED -> Code.UNAVAILABLE;
      case NONE, INTERNAL -> Code.INTERNAL;
    };
  }

  private static StatusRuntimeException status(Code code, String reason) {
    var info = ErrorInfo.newBuilder().setDomain(DOMAIN).setReason(reason).build();
    return StatusProto.toStatusRuntimeException(
        com.google.rpc.Status.newBuilder()
            .setCode(code.value())
            .setMessage(reason)
            .addDetails(Any.pack(info))
            .build());
  }
}
