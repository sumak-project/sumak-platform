package ec.gob.sumak.works.adapter.in;

import com.google.protobuf.Any;
import com.google.rpc.ErrorInfo;
import ec.gob.sumak.works.application.DuplicateCupException;
import ec.gob.sumak.works.application.IdempotencyConflictException;
import ec.gob.sumak.works.application.StaleWorkVersionException;
import ec.gob.sumak.works.application.WorkNotFoundException;
import ec.gob.sumak.works.application.port.CallerAuthorityUnavailableException;
import ec.gob.sumak.works.application.port.CallerRejectedException;
import ec.gob.sumak.works.application.port.WorkStoreException;
import ec.gob.sumak.works.domain.WorkNotPublishableException;
import ec.gob.sumak.works.domain.WorkNotPublishedException;
import io.grpc.Status.Code;
import io.grpc.StatusRuntimeException;
import io.grpc.protobuf.StatusProto;

/**
 * Converts a failure into a status with a sanitized {@code ErrorInfo}. Only fixed values leave the
 * service: exception messages may carry identifiers or stored values.
 */
final class GrpcErrorMapper {
  static final String DOMAIN = "works.sumak";

  private GrpcErrorMapper() {}

  static StatusRuntimeException toStatus(RuntimeException failure) {
    return switch (failure) {
      case CallerRejectedException rejected ->
          rejected.reason() == CallerRejectedException.Reason.UNAUTHENTICATED
              ? status(Code.UNAUTHENTICATED, "UNAUTHENTICATED")
              : status(Code.PERMISSION_DENIED, "AUTHORIZATION_DENIED");
      case CallerAuthorityUnavailableException unavailable ->
          status(Code.UNAVAILABLE, "AUTHORIZATION_UNAVAILABLE");
      case WorkNotFoundException missing -> status(Code.NOT_FOUND, "WORK_NOT_FOUND");
      case StaleWorkVersionException stale -> status(Code.ABORTED, "VERSION_CONFLICT");
      case IdempotencyConflictException conflict ->
          status(Code.FAILED_PRECONDITION, "IDEMPOTENCY_CONFLICT");
      case WorkNotPublishableException published ->
          status(Code.FAILED_PRECONDITION, "WORK_NOT_PUBLISHABLE");
      case WorkNotPublishedException draft ->
          status(Code.FAILED_PRECONDITION, "WORK_NOT_PUBLISHED");
      case DuplicateCupException duplicate -> status(Code.ALREADY_EXISTS, "DUPLICATE_CUP");
      case WorkStoreException store -> status(Code.UNAVAILABLE, "STORE_UNAVAILABLE");
      case IllegalArgumentException invalid -> status(Code.INVALID_ARGUMENT, "INVALID_REQUEST");
      default -> status(Code.INTERNAL, "INTERNAL");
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
