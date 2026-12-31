package ec.gob.sumak.voteeligibility.adapter.in;

import com.google.protobuf.Any;
import com.google.rpc.ErrorInfo;
import ec.gob.sumak.voteeligibility.application.IdempotencyConflictException;
import ec.gob.sumak.voteeligibility.application.VersionConflictException;
import ec.gob.sumak.voteeligibility.application.VoteProcessNotFoundException;
import ec.gob.sumak.voteeligibility.application.port.BallotRejectedException;
import ec.gob.sumak.voteeligibility.application.port.BallotUnavailableException;
import ec.gob.sumak.voteeligibility.application.port.VoteStoreException;
import ec.gob.sumak.voteeligibility.domain.InvalidVoteProcessException;
import ec.gob.sumak.voteeligibility.domain.OptionNotFoundException;
import ec.gob.sumak.voteeligibility.domain.VoteProcessNotOpenException;
import ec.gob.sumak.voteeligibility.domain.VoteProcessStateException;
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
      case VoteProcessNotFoundException missing -> status(Code.NOT_FOUND, "PROCESS_NOT_FOUND");
      case OptionNotFoundException missing -> status(Code.NOT_FOUND, "OPTION_NOT_FOUND");
      case VoteProcessNotOpenException state ->
          status(Code.FAILED_PRECONDITION, "PROCESS_NOT_OPEN");
      case VoteProcessStateException state -> status(Code.FAILED_PRECONDITION, "PROCESS_NOT_DRAFT");
      case VersionConflictException version -> status(Code.ABORTED, "VERSION_CONFLICT");
      case BallotRejectedException rejected ->
          status(
              Code.FAILED_PRECONDITION,
              "BALLOT_REJECTED",
              java.util.Map.of("ballot_reason", rejected.reason()));
      case BallotUnavailableException unavailable -> status(Code.UNAVAILABLE, "BALLOT_UNAVAILABLE");
      case VoteStoreException store -> status(Code.UNAVAILABLE, "STORE_UNAVAILABLE");
      case InvalidVoteProcessException invalid -> status(Code.INVALID_ARGUMENT, "INVALID_REQUEST");
      case IllegalArgumentException invalid -> status(Code.INVALID_ARGUMENT, "INVALID_REQUEST");
      case NullPointerException invalid -> status(Code.INVALID_ARGUMENT, "INVALID_REQUEST");
      default -> status(Code.INTERNAL, "INTERNAL");
    };
  }

  private static StatusRuntimeException status(Code code, String reason) {
    return status(code, reason, java.util.Map.of());
  }

  private static StatusRuntimeException status(
      Code code, String reason, java.util.Map<String, String> metadata) {
    var info =
        ErrorInfo.newBuilder().setDomain(DOMAIN).setReason(reason).putAllMetadata(metadata).build();
    return StatusProto.toStatusRuntimeException(
        com.google.rpc.Status.newBuilder()
            .setCode(code.value())
            .setMessage(reason)
            .addDetails(Any.pack(info))
            .build());
  }
}
