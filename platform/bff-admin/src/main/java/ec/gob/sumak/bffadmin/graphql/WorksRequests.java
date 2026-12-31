package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.bffadmin.ApiError;
import ec.gob.sumak.contracts.works.v1.CreateWorkRequest;
import ec.gob.sumak.contracts.works.v1.PublishWorkRequest;
import ec.gob.sumak.contracts.works.v1.RegisterPaymentVoucherRequest;
import ec.gob.sumak.contracts.works.v1.UpdateWorkProgressRequest;
import ec.gob.sumak.contracts.works.v1.UpdateWorkRequest;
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

  record WorkInput(
      String title,
      String titleKi,
      String description,
      String descriptionKi,
      String cup,
      String parishRef,
      String programRef,
      String budgetLineRef,
      String sectorRef,
      String sectorName,
      String sectorNameKi,
      String categoryName,
      String categoryNameKi,
      String workType,
      int fiscalYear,
      String plannedStart,
      String plannedEnd,
      String plannedAmount,
      String supervisorName,
      int phase,
      boolean carryover) {}

  record CreateWorkInput(String commandId, WorkInput work) {}

  record UpdateWorkInput(String workId, int expectedVersion, String commandId, WorkInput work) {}

  record UpdateWorkProgressInput(
      String workId,
      int expectedVersion,
      String commandId,
      double physicalProgress,
      double financialProgress,
      int phase) {}

  private WorksRequests() {}

  static CreateWorkRequest.Builder create(CreateWorkInput input) {
    return CreateWorkRequest.newBuilder()
        .setCommandId(Wire.uuid(input.commandId()))
        .setWork(work(input.work()));
  }

  static UpdateWorkRequest.Builder update(UpdateWorkInput input) {
    return UpdateWorkRequest.newBuilder()
        .setWorkRef(Wire.uuid(input.workId()))
        .setExpectedVersion(input.expectedVersion())
        .setCommandId(Wire.uuid(input.commandId()))
        .setWork(work(input.work()));
  }

  static UpdateWorkProgressRequest.Builder progress(UpdateWorkProgressInput input) {
    return UpdateWorkProgressRequest.newBuilder()
        .setWorkRef(Wire.uuid(input.workId()))
        .setExpectedVersion(input.expectedVersion())
        .setCommandId(Wire.uuid(input.commandId()))
        .setPhysicalProgress(input.physicalProgress())
        .setFinancialProgress(input.financialProgress())
        .setPhase(input.phase());
  }

  /** Only shapes are checked here (UUIDs, required text); works-svc owns the rules. */
  private static ec.gob.sumak.contracts.works.v1.WorkInput work(WorkInput in) {
    if (in == null || blank(in.title()) || blank(in.cup()) || blank(in.plannedAmount())) {
      throw new ApiError(ApiError.Code.VALIDATION_FAILED);
    }
    var work =
        ec.gob.sumak.contracts.works.v1.WorkInput.newBuilder()
            .setTitle(in.title())
            .setDescription(nullToEmpty(in.description()))
            .setCup(in.cup())
            .setParishRef(Wire.uuid(in.parishRef()))
            .setProgramRef(Wire.uuid(in.programRef()))
            .setBudgetLineRef(Wire.uuid(in.budgetLineRef()))
            .setSectorName(nullToEmpty(in.sectorName()))
            .setCategoryName(nullToEmpty(in.categoryName()))
            .setWorkType(nullToEmpty(in.workType()))
            .setFiscalYear(in.fiscalYear())
            .setPlannedStart(nullToEmpty(in.plannedStart()))
            .setPlannedEnd(nullToEmpty(in.plannedEnd()))
            .setPlannedAmount(in.plannedAmount())
            .setSupervisorName(nullToEmpty(in.supervisorName()))
            .setPhase(in.phase())
            .setCarryover(in.carryover())
            .setTitleKi(nullToEmpty(in.titleKi()))
            .setDescriptionKi(nullToEmpty(in.descriptionKi()))
            .setSectorNameKi(nullToEmpty(in.sectorNameKi()))
            .setCategoryNameKi(nullToEmpty(in.categoryNameKi()));
    if (in.sectorRef() != null) {
      work.setSectorRef(Wire.uuid(in.sectorRef()));
    }
    return work.build();
  }

  private static boolean blank(String value) {
    return value == null || value.isBlank();
  }

  private static String nullToEmpty(String value) {
    return value == null ? "" : value;
  }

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
