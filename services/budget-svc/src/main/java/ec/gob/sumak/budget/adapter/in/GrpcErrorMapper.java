package ec.gob.sumak.budget.adapter.in;

import com.google.protobuf.Any;
import com.google.rpc.ErrorInfo;
import ec.gob.sumak.budget.application.DuplicateEntryException;
import ec.gob.sumak.budget.application.IdempotencyConflictException;
import ec.gob.sumak.budget.application.ReferenceMismatchException;
import ec.gob.sumak.budget.application.ReferenceNotFoundException;
import ec.gob.sumak.budget.application.StaleVersionException;
import ec.gob.sumak.budget.application.port.BudgetStoreException;
import ec.gob.sumak.budget.application.port.CallerAuthorityUnavailableException;
import ec.gob.sumak.budget.application.port.CallerRejectedException;
import ec.gob.sumak.budget.domain.BudgetInvariantViolationException;
import ec.gob.sumak.budget.domain.BudgetVersionNotDraftException;
import ec.gob.sumak.budget.domain.FiscalYearClosedException;
import io.grpc.Status.Code;
import io.grpc.StatusRuntimeException;
import io.grpc.protobuf.StatusProto;

/**
 * Converts a failure into a status with a sanitized {@code ErrorInfo}. Only fixed values leave the
 * service: exception messages may carry identifiers or stored values.
 */
final class GrpcErrorMapper {
  static final String DOMAIN = "budget.sumak";

  private GrpcErrorMapper() {}

  static StatusRuntimeException toStatus(RuntimeException failure) {
    return switch (failure) {
      case CallerRejectedException rejected ->
          rejected.reason() == CallerRejectedException.Reason.UNAUTHENTICATED
              ? status(Code.UNAUTHENTICATED, "UNAUTHENTICATED")
              : status(Code.PERMISSION_DENIED, "AUTHORIZATION_DENIED");
      case CallerAuthorityUnavailableException unavailable ->
          status(Code.UNAVAILABLE, "AUTHORIZATION_UNAVAILABLE");
      case ReferenceNotFoundException missing ->
          status(Code.NOT_FOUND, missing.kind().name() + "_NOT_FOUND");
      case StaleVersionException stale -> status(Code.ABORTED, "VERSION_CONFLICT");
      case DuplicateEntryException duplicate -> status(Code.ALREADY_EXISTS, "ALREADY_EXISTS");
      case IdempotencyConflictException conflict ->
          status(Code.FAILED_PRECONDITION, "IDEMPOTENCY_CONFLICT");
      case FiscalYearClosedException closed ->
          status(Code.FAILED_PRECONDITION, "FISCAL_YEAR_CLOSED");
      case BudgetVersionNotDraftException published ->
          status(Code.FAILED_PRECONDITION, "BUDGET_VERSION_NOT_DRAFT");
      case ReferenceMismatchException mismatch ->
          status(Code.FAILED_PRECONDITION, "REFERENCE_MISMATCH");
      case BudgetStoreException store -> status(Code.UNAVAILABLE, "STORE_UNAVAILABLE");
      case BudgetInvariantViolationException invariant ->
          status(Code.INVALID_ARGUMENT, "BUDGET_INVARIANT_VIOLATED");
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
