package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.bffadmin.backend.CallContext;
import ec.gob.sumak.bffadmin.telegram.NotificationBackend;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;
import reactor.core.publisher.Mono;

/**
 * The Telegram connection and push device operations of the authenticated user. A rejected caller
 * fails before its arguments are mapped and never reaches the backend.
 */
@Controller
class NotificationController {
  private final NotificationBackend backend;

  NotificationController(NotificationBackend backend) {
    this.backend = backend;
  }

  @QueryMapping
  Mono<NotificationViews.TelegramLinkStatus> myTelegramLink(
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> NotificationRequests.status(caller))
        .flatMap(request -> backend.telegramLinkStatus(caller, request))
        .map(NotificationViews::status);
  }

  @MutationMapping
  Mono<NotificationViews.TelegramLinkOffer> createTelegramLink(
      @Argument String commandId, @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> NotificationRequests.create(caller, commandId))
        .flatMap(request -> backend.createTelegramLink(caller, request))
        .map(NotificationViews::offer);
  }

  /** The token is an argument only: it is forwarded to notification-svc and never logged. */
  @MutationMapping
  Mono<NotificationViews.DeviceRegistration> registerMyDevice(
      @Argument String commandId,
      @Argument String deviceKey,
      @Argument String platform,
      @Argument String fcmToken,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(
            caller,
            () -> NotificationRequests.register(caller, commandId, deviceKey, platform, fcmToken))
        .flatMap(request -> backend.registerDevice(caller, request))
        .map(NotificationViews::registration);
  }

  @MutationMapping
  Mono<NotificationViews.DeviceRevocation> revokeMyDevice(
      @Argument String deviceKey, @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> NotificationRequests.revoke(caller, deviceKey))
        .flatMap(request -> backend.revokeDevice(caller, request))
        .map(NotificationViews::revocation);
  }
}
