package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.bffadmin.ApiError;
import ec.gob.sumak.contracts.budget.v1.AddBudgetLineRequest;
import ec.gob.sumak.contracts.budget.v1.AddBudgetProgramRequest;
import ec.gob.sumak.contracts.budget.v1.AddFundingSourceRequest;
import ec.gob.sumak.contracts.budget.v1.CloseFiscalYearRequest;
import ec.gob.sumak.contracts.budget.v1.CreateBudgetVersionRequest;
import ec.gob.sumak.contracts.budget.v1.CreateFiscalYearRequest;
import ec.gob.sumak.contracts.budget.v1.FundingKind;
import ec.gob.sumak.contracts.budget.v1.PublishBudgetVersionRequest;
import ec.gob.sumak.contracts.budget.v1.PublishedBudgetsRequest;

/**
 * Translates GraphQL arguments into budget-svc requests. Only the shape of values is checked
 * (UUIDs, page bounds, enum); amounts, ranges and the budget invariants belong to budget-svc.
 */
final class BudgetRequests {
  /** Same bound as budget-svc. */
  static final int MAX_PAGE_SIZE = 50;

  private static final String KIND_PREFIX = "FUNDING_KIND_";

  record CreateFiscalYearInput(int year, String commandId) {}

  record CreateBudgetVersionInput(String fiscalYearRef, String commandId) {}

  record AddFundingSourceInput(
      String fiscalYearRef,
      String code,
      String name,
      String kind,
      String estimatedAmount,
      String commandId) {}

  record AddBudgetProgramInput(
      String fiscalYearRef,
      String code,
      String name,
      String description,
      String parishRef,
      String commandId) {}

  record AddBudgetLineInput(
      String budgetVersionRef,
      String programRef,
      String classifierItemRef,
      String fundingSourceRef,
      String initialAmount,
      String codifiedAmount,
      String committedAmount,
      String accruedAmount,
      String paidAmount,
      String commandId) {}

  record PublishBudgetVersionInput(
      String budgetVersionRef, int expectedVersion, String commandId) {}

  record CloseFiscalYearInput(String fiscalYearRef, int expectedVersion, String commandId) {}

  private BudgetRequests() {}

  static CreateFiscalYearRequest.Builder createYear(CreateFiscalYearInput input) {
    return CreateFiscalYearRequest.newBuilder()
        .setYear(input.year())
        .setCommandId(Wire.uuid(input.commandId()));
  }

  static CreateBudgetVersionRequest.Builder createVersion(CreateBudgetVersionInput input) {
    return CreateBudgetVersionRequest.newBuilder()
        .setFiscalYearRef(Wire.uuid(input.fiscalYearRef()))
        .setCommandId(Wire.uuid(input.commandId()));
  }

  static AddFundingSourceRequest.Builder fundingSource(AddFundingSourceInput input) {
    return AddFundingSourceRequest.newBuilder()
        .setFiscalYearRef(Wire.uuid(input.fiscalYearRef()))
        .setCode(input.code())
        .setName(input.name())
        .setKind(kind(input.kind()))
        .setEstimatedAmount(input.estimatedAmount())
        .setCommandId(Wire.uuid(input.commandId()));
  }

  static AddBudgetProgramRequest.Builder program(AddBudgetProgramInput input) {
    var request =
        AddBudgetProgramRequest.newBuilder()
            .setFiscalYearRef(Wire.uuid(input.fiscalYearRef()))
            .setCode(input.code())
            .setName(input.name())
            .setDescription(input.description())
            .setCommandId(Wire.uuid(input.commandId()));
    if (input.parishRef() != null) {
      request.setParishRef(Wire.uuid(input.parishRef()));
    }
    return request;
  }

  static AddBudgetLineRequest.Builder line(AddBudgetLineInput input) {
    return AddBudgetLineRequest.newBuilder()
        .setBudgetVersionRef(Wire.uuid(input.budgetVersionRef()))
        .setProgramRef(Wire.uuid(input.programRef()))
        .setClassifierItemRef(Wire.uuid(input.classifierItemRef()))
        .setFundingSourceRef(Wire.uuid(input.fundingSourceRef()))
        .setInitialAmount(input.initialAmount())
        .setCodifiedAmount(input.codifiedAmount())
        .setCommittedAmount(input.committedAmount())
        .setAccruedAmount(input.accruedAmount())
        .setPaidAmount(input.paidAmount())
        .setCommandId(Wire.uuid(input.commandId()));
  }

  static PublishBudgetVersionRequest.Builder publish(PublishBudgetVersionInput input) {
    return PublishBudgetVersionRequest.newBuilder()
        .setBudgetVersionRef(Wire.uuid(input.budgetVersionRef()))
        .setExpectedVersion(input.expectedVersion())
        .setCommandId(Wire.uuid(input.commandId()));
  }

  static CloseFiscalYearRequest.Builder close(CloseFiscalYearInput input) {
    return CloseFiscalYearRequest.newBuilder()
        .setFiscalYearRef(Wire.uuid(input.fiscalYearRef()))
        .setExpectedVersion(input.expectedVersion())
        .setCommandId(Wire.uuid(input.commandId()));
  }

  static PublishedBudgetsRequest.Builder published(Integer year, int first, String after) {
    if (first < 1 || first > MAX_PAGE_SIZE) {
      throw new ApiError(ApiError.Code.VALIDATION_FAILED);
    }
    var request = PublishedBudgetsRequest.newBuilder().setFirst(first);
    if (year != null) {
      request.setYear(year);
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

  private static FundingKind kind(String kind) {
    try {
      return FundingKind.valueOf(KIND_PREFIX + kind);
    } catch (IllegalArgumentException | NullPointerException unknown) {
      throw new ApiError(ApiError.Code.VALIDATION_FAILED);
    }
  }
}
