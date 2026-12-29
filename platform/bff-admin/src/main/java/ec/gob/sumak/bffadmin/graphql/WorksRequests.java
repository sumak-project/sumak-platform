package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.bffadmin.ApiError;
import ec.gob.sumak.contracts.works.v1.PublishWorkRequest;
import ec.gob.sumak.contracts.works.v1.RegisterPaymentVoucherRequest;
import ec.gob.sumak.contracts.works.v1.WorksRequest;

/**
 * Translates GraphQL arguments into works-svc requests. Only the shape of values is checked (UUIDs,
 * page bounds, non-empty amount); the amount rules and the work state belong to works-svc.
 */
final class WorksRequests {
  /** Same bound as works-svc. */
  static final int MAX_PAGE_SIZE = 50;

  record PublishWorkInput(
      String workId, String incidentRef, int expectedVersion, String commandId) {}

  record RegisterPaymentVoucherInput(
      String certificateRef,
      String workId,
      String lineRef,
      String requestRef,
      String claimedAmount) {}

  private WorksRequests() {}

  static PublishWorkRequest.Builder publish(PublishWorkInput input) {
    var request =
        PublishWorkRequest.newBuilder()
            .setWorkRef(Wire.uuid(input.workId()))
            .setExpectedVersion(input.expectedVersion())
            .setCommandId(Wire.uuid(input.commandId()));
    if (input.incidentRef() != null) {
      request.setIncidentRef(Wire.uuid(input.incidentRef()));
    }
    return request;
  }

  static RegisterPaymentVoucherRequest.Builder voucher(RegisterPaymentVoucherInput input) {
    if (input.claimedAmount() == null || input.claimedAmount().isBlank()) {
      throw new ApiError(ApiError.Code.VALIDATION_FAILED);
    }
    return RegisterPaymentVoucherRequest.newBuilder()
        .setCertificateRef(Wire.uuid(input.certificateRef()))
        .setWorkRef(Wire.uuid(input.workId()))
        .setLineRef(Wire.uuid(input.lineRef()))
        .setRequestRef(Wire.uuid(input.requestRef()))
        .setClaimedAmount(input.claimedAmount());
  }

  static WorksRequest.Builder works(String parishRef, int first, String after) {
    if (first < 1 || first > MAX_PAGE_SIZE) {
      throw new ApiError(ApiError.Code.VALIDATION_FAILED);
    }
    var request = WorksRequest.newBuilder().setFirst(first);
    if (parishRef != null) {
      request.setParishRef(Wire.uuid(parishRef));
    }
    if (after != null) {
      // An empty value means "no cursor" on the wire and would restart the listing.
      if (after.isEmpty()) {
        throw new ApiError(ApiError.Code.VALIDATION_FAILED);
      }
      request.setAfter(after);
    }
    return request;
  }
}
