package ec.gob.sumak.bffadmin.support;

import ec.gob.sumak.contracts.media.v1.CompleteMediaValidationRequest;
import ec.gob.sumak.contracts.media.v1.CompleteMediaValidationResponse;
import ec.gob.sumak.contracts.media.v1.ConfirmMediaUploadRequest;
import ec.gob.sumak.contracts.media.v1.ConfirmMediaUploadResponse;
import ec.gob.sumak.contracts.media.v1.CreateUploadIntentRequest;
import ec.gob.sumak.contracts.media.v1.CreateUploadIntentResponse;
import ec.gob.sumak.contracts.media.v1.MediaServiceGrpc;
import ec.gob.sumak.contracts.media.v1.RefreshUploadIntentRequest;
import io.grpc.stub.StreamObserver;

/** Loopback stand-in for media-svc. */
public final class FakeMediaServer extends FakeGrpcServer {
  public FakeMediaServer() {
    start(new Service());
  }

  private final class Service extends MediaServiceGrpc.MediaServiceImplBase {
    @Override
    public void createUploadIntent(
        CreateUploadIntentRequest request, StreamObserver<CreateUploadIntentResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void confirmMediaUpload(
        ConfirmMediaUploadRequest request, StreamObserver<ConfirmMediaUploadResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void refreshUploadIntent(
        RefreshUploadIntentRequest request, StreamObserver<CreateUploadIntentResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void completeMediaValidation(
        CompleteMediaValidationRequest request,
        StreamObserver<CompleteMediaValidationResponse> observer) {
      answer(request, observer);
    }
  }
}
