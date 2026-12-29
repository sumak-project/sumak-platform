package ec.gob.sumak.bffadmin.support;

import ec.gob.sumak.contracts.budget.v1.AddBudgetLineRequest;
import ec.gob.sumak.contracts.budget.v1.AddBudgetProgramRequest;
import ec.gob.sumak.contracts.budget.v1.AddFundingSourceRequest;
import ec.gob.sumak.contracts.budget.v1.BudgetServiceGrpc;
import ec.gob.sumak.contracts.budget.v1.CloseFiscalYearRequest;
import ec.gob.sumak.contracts.budget.v1.CommandResponse;
import ec.gob.sumak.contracts.budget.v1.CreateBudgetVersionRequest;
import ec.gob.sumak.contracts.budget.v1.CreateFiscalYearRequest;
import ec.gob.sumak.contracts.budget.v1.PublishBudgetVersionRequest;
import ec.gob.sumak.contracts.budget.v1.PublishedBudgetsRequest;
import ec.gob.sumak.contracts.budget.v1.PublishedBudgetsResponse;
import io.grpc.stub.StreamObserver;

/** Loopback stand-in for budget-svc. */
public final class FakeBudgetServer extends FakeGrpcServer {
  public FakeBudgetServer() {
    start(new Service());
  }

  private final class Service extends BudgetServiceGrpc.BudgetServiceImplBase {
    @Override
    public void createFiscalYear(
        CreateFiscalYearRequest request, StreamObserver<CommandResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void createBudgetVersion(
        CreateBudgetVersionRequest request, StreamObserver<CommandResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void addFundingSource(
        AddFundingSourceRequest request, StreamObserver<CommandResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void addBudgetProgram(
        AddBudgetProgramRequest request, StreamObserver<CommandResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void addBudgetLine(
        AddBudgetLineRequest request, StreamObserver<CommandResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void publishBudgetVersion(
        PublishBudgetVersionRequest request, StreamObserver<CommandResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void closeFiscalYear(
        CloseFiscalYearRequest request, StreamObserver<CommandResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void publishedBudgets(
        PublishedBudgetsRequest request, StreamObserver<PublishedBudgetsResponse> observer) {
      answer(request, observer);
    }
  }
}
