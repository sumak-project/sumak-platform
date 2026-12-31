package ec.gob.sumak.engagement.adapter.in;

import com.google.protobuf.Any;
import com.google.rpc.ErrorInfo;
import ec.gob.sumak.engagement.application.IdempotencyConflictException;
import ec.gob.sumak.engagement.application.MeetingNotFoundException;
import ec.gob.sumak.engagement.application.NewsNotFoundException;
import ec.gob.sumak.engagement.application.VersionConflictException;
import ec.gob.sumak.engagement.application.port.EngagementStoreException;
import ec.gob.sumak.engagement.domain.InvalidContentException;
import ec.gob.sumak.engagement.domain.MeetingStateException;
import ec.gob.sumak.engagement.domain.NewsStateException;
import io.grpc.Status.Code;
import io.grpc.StatusRuntimeException;
import io.grpc.protobuf.StatusProto;

/**
 * Converts a failure into a status with a sanitized {@code ErrorInfo}. Only fixed values leave the
 * service: exception messages may carry identifiers or stored values.
 */
final class GrpcErrorMapper {
  static final String DOMAIN = "engagement.sumak";

  private GrpcErrorMapper() {}

  static StatusRuntimeException toStatus(RuntimeException failure) {
    return switch (failure) {
      case IdempotencyConflictException conflict ->
          status(Code.FAILED_PRECONDITION, "IDEMPOTENCY_CONFLICT");
      case NewsNotFoundException missing -> status(Code.NOT_FOUND, "NEWS_NOT_FOUND");
      case NewsStateException state ->
          status(
              Code.FAILED_PRECONDITION,
              state.editable() ? "NEWS_NOT_PUBLISHABLE" : "NEWS_NOT_EDITABLE");
      case MeetingNotFoundException missing -> status(Code.NOT_FOUND, "MEETING_NOT_FOUND");
      case MeetingStateException state ->
          status(
              Code.FAILED_PRECONDITION,
              switch (state.reason()) {
                case NOT_EDITABLE -> "MEETING_NOT_EDITABLE";
                case NOT_PUBLISHABLE -> "MEETING_NOT_PUBLISHABLE";
                case ACTA_NOT_PUBLISHABLE -> "ACTA_NOT_PUBLISHABLE";
              });
      case VersionConflictException version -> status(Code.ABORTED, "VERSION_CONFLICT");
      case EngagementStoreException store -> status(Code.UNAVAILABLE, "STORE_UNAVAILABLE");
      case InvalidContentException invalid -> status(Code.INVALID_ARGUMENT, "INVALID_REQUEST");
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
