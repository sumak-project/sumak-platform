package ec.gob.sumak.bffadmin.support;

import ec.gob.sumak.contracts.works.v1.PublishWorkRequest;
import ec.gob.sumak.contracts.works.v1.PublishWorkResponse;
import ec.gob.sumak.contracts.works.v1.RegisterPaymentVoucherRequest;
import ec.gob.sumak.contracts.works.v1.RegisterPaymentVoucherResponse;
import ec.gob.sumak.contracts.works.v1.WorksRequest;
import ec.gob.sumak.contracts.works.v1.WorksResponse;
import ec.gob.sumak.contracts.works.v1.WorksServiceGrpc;
import io.grpc.stub.StreamObserver;

/** Loopback stand-in for works-svc. */
public final class FakeWorksServer extends FakeGrpcServer {
  public FakeWorksServer() {
    start(new Service());
  }

  private final class Service extends WorksServiceGrpc.WorksServiceImplBase {
    @Override
    public void publishWork(
        PublishWorkRequest request, StreamObserver<PublishWorkResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void works(WorksRequest request, StreamObserver<WorksResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void publicWorks(WorksRequest request, StreamObserver<WorksResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void createWork(
        ec.gob.sumak.contracts.works.v1.CreateWorkRequest request,
        StreamObserver<ec.gob.sumak.contracts.works.v1.WorkChangeResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void updateWork(
        ec.gob.sumak.contracts.works.v1.UpdateWorkRequest request,
        StreamObserver<ec.gob.sumak.contracts.works.v1.WorkChangeResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void updateWorkProgress(
        ec.gob.sumak.contracts.works.v1.UpdateWorkProgressRequest request,
        StreamObserver<ec.gob.sumak.contracts.works.v1.WorkChangeResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void registerPaymentVoucher(
        RegisterPaymentVoucherRequest request,
        StreamObserver<RegisterPaymentVoucherResponse> observer) {
      answer(request, observer);
    }
  }
}
