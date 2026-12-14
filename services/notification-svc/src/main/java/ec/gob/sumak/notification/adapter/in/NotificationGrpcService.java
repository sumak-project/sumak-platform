package ec.gob.sumak.notification.adapter.in;

import com.google.protobuf.Any;
import com.google.protobuf.Timestamp;
import com.google.rpc.ErrorInfo;
import ec.gob.sumak.contracts.notification.v1.CountUnreadRequest;
import ec.gob.sumak.contracts.notification.v1.CountUnreadResponse;
import ec.gob.sumak.contracts.notification.v1.CreateTelegramLinkRequest;
import ec.gob.sumak.contracts.notification.v1.CreateTelegramLinkResponse;
import ec.gob.sumak.contracts.notification.v1.GetTelegramLinkStatusRequest;
import ec.gob.sumak.contracts.notification.v1.GetTelegramLinkStatusResponse;
import ec.gob.sumak.contracts.notification.v1.LinkTelegramDestinationRequest;
import ec.gob.sumak.contracts.notification.v1.LinkTelegramDestinationResponse;
import ec.gob.sumak.contracts.notification.v1.MarkNotificationReadRequest;
import ec.gob.sumak.contracts.notification.v1.MarkNotificationReadResponse;
import ec.gob.sumak.contracts.notification.v1.MyNotificationsRequest;
import ec.gob.sumak.contracts.notification.v1.MyNotificationsResponse;
import ec.gob.sumak.contracts.notification.v1.NotificationItem;
import ec.gob.sumak.contracts.notification.v1.NotificationServiceGrpc;
import ec.gob.sumak.contracts.notification.v1.RegisterDeviceRequest;
import ec.gob.sumak.contracts.notification.v1.RegisterDeviceResponse;
import ec.gob.sumak.contracts.notification.v1.RequestNotificationRequest;
import ec.gob.sumak.contracts.notification.v1.RequestNotificationResponse;
import ec.gob.sumak.contracts.notification.v1.RevokeDeviceRequest;
import ec.gob.sumak.contracts.notification.v1.RevokeDeviceResponse;
import ec.gob.sumak.contracts.notification.v1.UnlinkTelegramDestinationRequest;
import ec.gob.sumak.contracts.notification.v1.UnlinkTelegramDestinationResponse;
import ec.gob.sumak.logging.CorrelationId;
import ec.gob.sumak.notification.adapter.NotificationTelemetry;
import ec.gob.sumak.notification.application.DeviceDestinationService;
import ec.gob.sumak.notification.application.IdempotencyConflictException;
import ec.gob.sumak.notification.application.InboxQueryService;
import ec.gob.sumak.notification.application.MarkReadService;
import ec.gob.sumak.notification.application.NotificationNotFoundException;
import ec.gob.sumak.notification.application.NotificationUnavailableException;
import ec.gob.sumak.notification.application.RequestNotificationCommand;
import ec.gob.sumak.notification.application.RequestNotificationService;
import ec.gob.sumak.notification.application.TelegramDestinationService;
import ec.gob.sumak.notification.application.TelegramLinkService;
import ec.gob.sumak.notification.application.TemplateNotFoundException;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.protobuf.StatusProto;
import io.grpc.stub.StreamObserver;
import io.opentelemetry.api.trace.SpanKind;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Inbound adapter of {@code sumak.notification.v1.NotificationService}. Only fixed reason codes
 * leave the service: exception messages, references and variable values are never echoed or logged.
 */
public final class NotificationGrpcService
    extends NotificationServiceGrpc.NotificationServiceImplBase {
  private static final Logger LOG = LoggerFactory.getLogger(NotificationGrpcService.class);
  private static final String SERVICE = "sumak.notification.v1.NotificationService";
  static final String DOMAIN = "notification.sumak";

  /** The caller is authenticated by the service credential; idempotency is scoped to it. */
  static final String IDEMPOTENCY_SCOPE = "service-credential";

  private final RequestNotificationService requests;
  private final InboxQueryService queries;
  private final MarkReadService markRead;
  private final TelegramDestinationService destinations;
  private final TelegramLinkService links;
  private final DeviceDestinationService devices;
  private final NotificationTelemetry telemetry;

  public NotificationGrpcService(
      RequestNotificationService requests,
      InboxQueryService queries,
      MarkReadService markRead,
      TelegramDestinationService destinations,
      TelegramLinkService links,
      DeviceDestinationService devices,
      NotificationTelemetry telemetry) {
    this.requests = requests;
    this.queries = queries;
    this.markRead = markRead;
    this.destinations = destinations;
    this.links = links;
    this.devices = devices;
    this.telemetry = telemetry;
  }

  @Override
  public void requestNotification(
      RequestNotificationRequest request, StreamObserver<RequestNotificationResponse> observer) {
    call(
        "RequestNotification",
        "request_notification",
        observer,
        () -> {
          var outcome =
              requests.request(
                  IDEMPOTENCY_SCOPE,
                  new RequestNotificationCommand(
                      request.getTemplateCode(),
                      parse(request.getRecipientRef()),
                      parse(request.getEventRef()),
                      parse(request.getCommandId()),
                      request.getAllowedVariablesMap()));
          return RequestNotificationResponse.newBuilder()
              .setNotificationId(outcome.notificationId().toString())
              .setStatus(outcome.status())
              .build();
        });
  }

  @Override
  public void myNotifications(
      MyNotificationsRequest request, StreamObserver<MyNotificationsResponse> observer) {
    call(
        "MyNotifications",
        "my_notifications",
        observer,
        () -> {
          var page =
              queries.myNotifications(
                  parse(request.getRecipientRef()),
                  request.getUnreadOnly(),
                  request.getFirst(),
                  request.getAfter());
          var response =
              MyNotificationsResponse.newBuilder()
                  .setUnreadCount(page.unreadCount())
                  .setNextCursor(page.nextCursor());
          for (var entry : page.entries()) {
            var notification = entry.notification();
            var template = entry.template();
            var item =
                NotificationItem.newBuilder()
                    .setNotificationId(notification.id().toString())
                    .setTemplateCode(notification.messageType())
                    .setCreatedAt(timestamp(notification.createdAt()));
            if (template != null) {
              item.setTitle(template.renderTitle(notification.variables()))
                  .setBody(template.renderBody(notification.variables()));
            }
            if (notification.isRead()) {
              item.setReadAt(timestamp(notification.readAt()));
            }
            response.addItems(item);
          }
          return response.build();
        });
  }

  @Override
  public void markNotificationRead(
      MarkNotificationReadRequest request, StreamObserver<MarkNotificationReadResponse> observer) {
    call(
        "MarkNotificationRead",
        "mark_notification_read",
        observer,
        () -> {
          UUID recipient = parse(request.getRecipientRef());
          UUID notification = parse(request.getNotificationId());
          // The command id is required by the contract; the operation is idempotent by nature.
          parse(request.getCommandId());
          var readAt = markRead.markRead(recipient, notification);
          return MarkNotificationReadResponse.newBuilder()
              .setNotificationId(notification.toString())
              .setReadAt(timestamp(readAt))
              .build();
        });
  }

  @Override
  public void countUnread(
      CountUnreadRequest request, StreamObserver<CountUnreadResponse> observer) {
    call(
        "CountUnread",
        "count_unread",
        observer,
        () ->
            CountUnreadResponse.newBuilder()
                .setCount(queries.countUnread(parse(request.getRecipientRef())))
                .setAsOf(timestamp(Instant.now()))
                .build());
  }

  @Override
  public void linkTelegramDestination(
      LinkTelegramDestinationRequest request,
      StreamObserver<LinkTelegramDestinationResponse> observer) {
    call(
        "LinkTelegramDestination",
        "link_telegram_destination",
        observer,
        () ->
            LinkTelegramDestinationResponse.newBuilder()
                .setStatus(
                    destinations.link(
                        IDEMPOTENCY_SCOPE,
                        parse(request.getRecipientRef()),
                        request.getPhoneE164(),
                        request.getChatId(),
                        parse(request.getCommandId())))
                .build());
  }

  @Override
  public void unlinkTelegramDestination(
      UnlinkTelegramDestinationRequest request,
      StreamObserver<UnlinkTelegramDestinationResponse> observer) {
    call(
        "UnlinkTelegramDestination",
        "unlink_telegram_destination",
        observer,
        () ->
            UnlinkTelegramDestinationResponse.newBuilder()
                .setStatus(destinations.unlink(parse(request.getRecipientRef())))
                .build());
  }

  @Override
  public void createTelegramLink(
      CreateTelegramLinkRequest request, StreamObserver<CreateTelegramLinkResponse> observer) {
    call(
        "CreateTelegramLink",
        "create_telegram_link",
        observer,
        () -> {
          var link =
              links.create(
                  parse(request.getRecipientRef()),
                  request.getDisplayName(),
                  request.getPhoneE164(),
                  parse(request.getCommandId()));
          return CreateTelegramLinkResponse.newBuilder()
              .setDeepLink(link.deepLink())
              .setExpiresAt(timestamp(link.expiresAt()))
              .build();
        });
  }

  @Override
  public void getTelegramLinkStatus(
      GetTelegramLinkStatusRequest request,
      StreamObserver<GetTelegramLinkStatusResponse> observer) {
    call(
        "GetTelegramLinkStatus",
        "get_telegram_link_status",
        observer,
        () ->
            GetTelegramLinkStatusResponse.newBuilder()
                .setState(links.status(parse(request.getRecipientRef())).name())
                .build());
  }

  @Override
  public void registerDevice(
      RegisterDeviceRequest request, StreamObserver<RegisterDeviceResponse> observer) {
    call(
        "RegisterDevice",
        "register_fcm_device",
        observer,
        () ->
            RegisterDeviceResponse.newBuilder()
                .setStatus(
                    devices.register(
                        IDEMPOTENCY_SCOPE,
                        parse(request.getRecipientRef()),
                        request.getDeviceKey(),
                        request.getPlatform(),
                        request.getFcmToken(),
                        parse(request.getCommandId())))
                .build());
  }

  @Override
  public void revokeDevice(
      RevokeDeviceRequest request, StreamObserver<RevokeDeviceResponse> observer) {
    call(
        "RevokeDevice",
        "revoke_fcm_device",
        observer,
        () ->
            RevokeDeviceResponse.newBuilder()
                .setStatus(devices.revoke(parse(request.getRecipientRef()), request.getDeviceKey()))
                .build());
  }

  /** Common envelope: correlation id, server span, MDC, outcome logs and error mapping. */
  private <R> void call(
      String method, String operation, StreamObserver<R> observer, Supplier<R> work) {
    long started = System.nanoTime();
    try (var correlation =
        CorrelationId.open(ServiceCredentialInterceptor.INBOUND_CORRELATION_ID.get())) {
      var span =
          telemetry.start(
              SERVICE + "/" + method,
              SpanKind.SERVER,
              ServiceCredentialInterceptor.TRACE_HEADERS.get());
      span.setAttribute("rpc.system", "grpc");
      span.setAttribute("rpc.service", SERVICE);
      span.setAttribute("rpc.method", method);
      StatusRuntimeException failure = null;
      R response = null;
      try (var current = span.makeCurrent();
          var mdc = telemetry.mdc(span)) {
        LOG.atDebug().addKeyValue("operation", operation).log("gRPC call started");
        try {
          response = work.get();
          LOG.atInfo()
              .addKeyValue("operation", operation)
              .addKeyValue("duration_ms", millisSince(started))
              .log("gRPC call completed");
          span.setAttribute("rpc.grpc.status_code", 0L);
        } catch (RuntimeException error) {
          failure = toStatus(error);
          span.setAttribute("rpc.grpc.status_code", (long) failure.getStatus().getCode().value());
          if (failure.getStatus().getCode() == Status.Code.INTERNAL) {
            NotificationTelemetry.fail(span, error);
            LOG.atError()
                .addKeyValue("operation", operation)
                .addKeyValue("error_code", "INTERNAL")
                .addKeyValue("duration_ms", millisSince(started))
                .log("gRPC call failed: {}", error.getClass().getName());
          } else {
            LOG.atWarn()
                .addKeyValue("operation", operation)
                .addKeyValue("error_code", failure.getStatus().getCode().name())
                .addKeyValue("duration_ms", millisSince(started))
                .log("gRPC call rejected");
          }
        }
      } finally {
        span.end();
      }
      // Reply after the span ended so the caller never observes an unfinished server span.
      if (failure != null) {
        observer.onError(failure);
      } else {
        observer.onNext(response);
        observer.onCompleted();
      }
    }
  }

  private static UUID parse(String reference) {
    try {
      return UUID.fromString(reference);
    } catch (IllegalArgumentException invalid) {
      throw new IllegalArgumentException("reference must be a UUID");
    }
  }

  private static Timestamp timestamp(Instant instant) {
    return Timestamp.newBuilder()
        .setSeconds(instant.getEpochSecond())
        .setNanos(instant.getNano())
        .build();
  }

  static StatusRuntimeException toStatus(RuntimeException failure) {
    return switch (failure) {
      case NotificationNotFoundException missing ->
          status(Status.Code.NOT_FOUND, "NOTIFICATION_NOT_FOUND");
      case TemplateNotFoundException missing -> status(Status.Code.NOT_FOUND, "TEMPLATE_NOT_FOUND");
      case IdempotencyConflictException conflict ->
          status(Status.Code.ALREADY_EXISTS, "IDEMPOTENCY_CONFLICT");
      case NotificationUnavailableException unavailable ->
          status(Status.Code.UNAVAILABLE, "STORE_UNAVAILABLE");
      case IllegalArgumentException invalid ->
          status(Status.Code.INVALID_ARGUMENT, "INVALID_REQUEST");
      default -> status(Status.Code.INTERNAL, "INTERNAL");
    };
  }

  static StatusRuntimeException status(Status.Code code, String reason) {
    var info = ErrorInfo.newBuilder().setDomain(DOMAIN).setReason(reason).build();
    return StatusProto.toStatusRuntimeException(
        com.google.rpc.Status.newBuilder()
            .setCode(code.value())
            .setMessage(reason)
            .addDetails(Any.pack(info))
            .build());
  }

  private static long millisSince(long startedNanos) {
    return (System.nanoTime() - startedNanos) / 1_000_000;
  }
}
