package ec.gob.sumak.bffadmin.support;

import ec.gob.sumak.contracts.notification.v1.CreateTelegramLinkRequest;
import ec.gob.sumak.contracts.notification.v1.CreateTelegramLinkResponse;
import ec.gob.sumak.contracts.notification.v1.GetTelegramLinkStatusRequest;
import ec.gob.sumak.contracts.notification.v1.GetTelegramLinkStatusResponse;
import ec.gob.sumak.contracts.notification.v1.NotificationServiceGrpc;
import io.grpc.stub.StreamObserver;

/** Loopback stand-in for notification-svc. */
public final class FakeNotificationServer extends FakeGrpcServer {
  public FakeNotificationServer() {
    start(new Service());
  }

  private final class Service extends NotificationServiceGrpc.NotificationServiceImplBase {
    @Override
    public void getTelegramLinkStatus(
        GetTelegramLinkStatusRequest request,
        StreamObserver<GetTelegramLinkStatusResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void createTelegramLink(
        CreateTelegramLinkRequest request, StreamObserver<CreateTelegramLinkResponse> observer) {
      answer(request, observer);
    }
  }
}
