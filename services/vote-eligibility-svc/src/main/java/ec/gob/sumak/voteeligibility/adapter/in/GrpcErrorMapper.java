package ec.gob.sumak.voteeligibility.adapter.in;

import com.google.protobuf.Any;
import com.google.rpc.ErrorInfo;
import ec.gob.sumak.voteeligibility.application.IdempotencyConflictException;
import ec.gob.sumak.voteeligibility.application.port.VoteStoreException;
import ec.gob.sumak.voteeligibility.domain.InvalidVoteProcessException;
import io.grpc.Status.Code;
import io.grpc.StatusRuntimeException;
import io.grpc.protobuf.StatusProto;

/**
 * Converts a failure into a status with a sanitized {@code ErrorInfo}. Only fixed values leave the
 * service: exception messages may carry identifiers or stored values.
 */
final class GrpcErrorMapper {
  static final String DOMAIN = "voteeligibility.sumak";

  private GrpcErrorMapper() {}

  static StatusRuntimeException toStatus(RuntimeException failure) {
    return switch (failure) {
      case IdempotencyConflictException conflict ->
          status(Code.FAILED_PRECONDITION, "IDEMPOTENCY_CONFLICT");
      case VoteStoreException store -> status(Code.UNAVAILABLE, "STORE_UNAVAILABLE");
      case InvalidVoteProcessException invalid -> status(Code.INVALID_ARGUMENT, "INVALID_REQUEST");
      case IllegalArgumentException invalid -> status(Code.INVALID_ARGUMENT, "INVALID_REQUEST");
      case NullPointerException invalid -> status(Code.INVALID_ARGUMENT, "INVALID_REQUEST");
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
