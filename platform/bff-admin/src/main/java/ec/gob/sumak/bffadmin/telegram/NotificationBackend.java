package ec.gob.sumak.bffadmin.telegram;

import com.google.common.util.concurrent.ListenableFuture;
import ec.gob.sumak.bffadmin.ApiError;
import ec.gob.sumak.bffadmin.backend.CallContext;
import ec.gob.sumak.bffadmin.backend.GrpcClient;
import ec.gob.sumak.contracts.notification.v1.CreateTelegramLinkRequest;
import ec.gob.sumak.contracts.notification.v1.CreateTelegramLinkResponse;
import ec.gob.sumak.contracts.notification.v1.GetTelegramLinkStatusRequest;
import ec.gob.sumak.contracts.notification.v1.GetTelegramLinkStatusResponse;
import ec.gob.sumak.contracts.notification.v1.NotificationServiceGrpc;
import ec.gob.sumak.contracts.notification.v1.NotificationServiceGrpc.NotificationServiceFutureStub;
import ec.gob.sumak.contracts.notification.v1.RegisterDeviceRequest;
import ec.gob.sumak.contracts.notification.v1.RegisterDeviceResponse;
import ec.gob.sumak.contracts.notification.v1.RequestContext;
import ec.gob.sumak.contracts.notification.v1.RevokeDeviceRequest;
import ec.gob.sumak.contracts.notification.v1.RevokeDeviceResponse;
import io.opentelemetry.api.OpenTelemetry;
import java.time.Duration;
import java.util.function.BiFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

/**
 * Client of {@code sumak.notification.v1.NotificationService}. notification-svc authenticates this
 * BFF with a service token, not with the user token; the recipient is always the subject of the
 * verified user token. Optional: without a service token no channel is opened and every operation
 * answers {@code UNAVAILABLE}.
 */
public final class NotificationBackend implements AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(NotificationBackend.class);

  private final GrpcClient client;

  NotificationBackend(
      String target,
      String serviceToken,
      Duration queryDeadline,
      Duration commandDeadline,
      OpenTelemetry telemetry) {
    if (serviceToken == null || serviceToken.isBlank()) {
      this.client = null;
      LOG.atWarn()
          .addKeyValue("operation", "configure_notification_backend")
          .log("notification service token not configured; Telegram operations are unavailable");
    } else {
      this.client =
          new GrpcClient(
              "notification",
              target,
              queryDeadline,
              commandDeadline,
              telemetry,
              serviceToken.strip());
    }
  }

  public Mono<GetTelegramLinkStatusResponse> telegramLinkStatus(
      CallContext caller, GetTelegramLinkStatusRequest.Builder request) {
    return call(
        false,
        "GET_TELEGRAM_LINK_STATUS",
        caller,
        (stub, context) -> stub.getTelegramLinkStatus(request.setContext(context).build()));
  }

  public Mono<CreateTelegramLinkResponse> createTelegramLink(
      CallContext caller, CreateTelegramLinkRequest.Builder request) {
    return call(
        true,
        "CREATE_TELEGRAM_LINK",
        caller,
        (stub, context) -> stub.createTelegramLink(request.setContext(context).build()));
  }

  public Mono<RegisterDeviceResponse> registerDevice(
      CallContext caller, RegisterDeviceRequest.Builder request) {
    return call(
        true,
        "REGISTER_DEVICE",
        caller,
        (stub, context) -> stub.registerDevice(request.setContext(context).build()));
  }

  public Mono<RevokeDeviceResponse> revokeDevice(
      CallContext caller, RevokeDeviceRequest.Builder request) {
    return call(
        true,
        "REVOKE_DEVICE",
        caller,
        (stub, context) -> stub.revokeDevice(request.setContext(context).build()));
  }

  private <T> Mono<T> call(
      boolean command,
      String operation,
      CallContext caller,
      BiFunction<NotificationServiceFutureStub, RequestContext, ListenableFuture<T>> invocation) {
    if (client == null) {
      LOG.atWarn()
          .addKeyValue("operation", operation)
          .addKeyValue("correlation_id", caller.correlationId())
          .addKeyValue("error_code", ApiError.Code.UNAVAILABLE.name())
          .log("notification backend not configured");
      return Mono.error(new ApiError(ApiError.Code.UNAVAILABLE));
    }
    var context = RequestContext.newBuilder().setRequestId(caller.requestId()).build();
    if (command) {
      return client.command(
          operation,
          caller,
          NotificationServiceGrpc::newFutureStub,
          stub -> invocation.apply(stub, context));
    }
    return client.query(
        operation,
        caller,
        NotificationServiceGrpc::newFutureStub,
        stub -> invocation.apply(stub, context));
  }

  @Override
  public void close() {
    if (client != null) {
      client.close();
    }
  }
}
