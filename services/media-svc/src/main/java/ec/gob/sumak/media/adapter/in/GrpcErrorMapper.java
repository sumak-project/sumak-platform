package ec.gob.sumak.media.adapter.in;

import com.google.protobuf.Any;
import com.google.rpc.ErrorInfo;
import ec.gob.sumak.media.application.IdempotencyConflictException;
import ec.gob.sumak.media.application.IntentNotActiveException;
import ec.gob.sumak.media.application.IntentNotFoundException;
import ec.gob.sumak.media.application.ObjectNotUploadedException;
import ec.gob.sumak.media.application.UploadNotAllowedException;
import ec.gob.sumak.media.application.port.CallerAuthorityUnavailableException;
import ec.gob.sumak.media.application.port.CallerRejectedException;
import ec.gob.sumak.media.application.port.MediaStoreException;
import ec.gob.sumak.media.application.port.StorageUnavailableException;
import ec.gob.sumak.media.domain.InvalidTransitionException;
import io.grpc.Status.Code;
import io.grpc.StatusRuntimeException;
import io.grpc.protobuf.StatusProto;

/**
 * Converts a failure into a status with a sanitized {@code ErrorInfo}. Only fixed values leave the
 * service: exception messages may carry identifiers or stored values.
 */
final class GrpcErrorMapper {
  static final String DOMAIN = "media.sumak";

  private GrpcErrorMapper() {}

  static StatusRuntimeException toStatus(RuntimeException failure) {
    return switch (failure) {
      case CallerRejectedException rejected ->
          rejected.reason() == CallerRejectedException.Reason.UNAUTHENTICATED
              ? status(Code.UNAUTHENTICATED, "UNAUTHENTICATED")
              : status(Code.PERMISSION_DENIED, "AUTHORIZATION_DENIED");
      case CallerAuthorityUnavailableException unavailable ->
          status(Code.UNAVAILABLE, "AUTHORIZATION_UNAVAILABLE");
      case UploadNotAllowedException notAllowed ->
          status(Code.INVALID_ARGUMENT, "UPLOAD_NOT_ALLOWED");
      case IntentNotFoundException missing -> status(Code.NOT_FOUND, "INTENT_NOT_FOUND");
      case IntentNotActiveException inactive ->
          status(Code.FAILED_PRECONDITION, "INTENT_NOT_ACTIVE");
      case ObjectNotUploadedException absent ->
          status(Code.FAILED_PRECONDITION, "OBJECT_NOT_UPLOADED");
      case IdempotencyConflictException conflict ->
          status(Code.FAILED_PRECONDITION, "IDEMPOTENCY_CONFLICT");
      case StorageUnavailableException storage -> status(Code.UNAVAILABLE, "STORAGE_UNAVAILABLE");
      case MediaStoreException store -> status(Code.UNAVAILABLE, "STORE_UNAVAILABLE");
      case InvalidTransitionException invalid -> status(Code.FAILED_PRECONDITION, "INVALID_STATE");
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
