package ec.gob.sumak.notification.adapter.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.protobuf.Descriptors.FieldDescriptor;
import ec.gob.sumak.contracts.notification.v1.CountUnreadRequest;
import ec.gob.sumak.contracts.notification.v1.CreateTelegramLinkRequest;
import ec.gob.sumak.contracts.notification.v1.GetTelegramLinkStatusRequest;
import ec.gob.sumak.contracts.notification.v1.MarkNotificationReadRequest;
import ec.gob.sumak.contracts.notification.v1.MyNotificationsRequest;
import ec.gob.sumak.contracts.notification.v1.NotificationItem;
import ec.gob.sumak.contracts.notification.v1.NotificationServiceGrpc;
import ec.gob.sumak.contracts.notification.v1.RegisterDeviceRequest;
import ec.gob.sumak.contracts.notification.v1.RequestNotificationRequest;
import ec.gob.sumak.contracts.notification.v1.RevokeDeviceRequest;
import ec.gob.sumak.notification.adapter.NotificationTelemetry;
import ec.gob.sumak.notification.adapter.TestTelemetry;
import ec.gob.sumak.notification.application.InMemoryFcm;
import ec.gob.sumak.notification.application.InMemoryStores;
import ec.gob.sumak.notification.application.InboxQueryService;
import ec.gob.sumak.notification.application.MarkReadService;
import ec.gob.sumak.notification.application.RequestNotificationService;
import ec.gob.sumak.notification.domain.MessageTemplate;
import ec.gob.sumak.notification.logging.LogCapture;
import ec.gob.sumak.resilience.Policy;
import io.grpc.CallCredentials;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerInterceptors;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.protobuf.StatusProto;
import io.opentelemetry.api.trace.SpanKind;
import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class NotificationGrpcServiceTest {
  private static final String TOKEN = "synthetic-service-token";
  private static final String SENSITIVE = "synthetic-sensitive-value-4711";

  private final InMemoryStores stores = new InMemoryStores();
  private final UUID recipient = UUID.randomUUID();
  private Server server;
  private ManagedChannel channel;
  private TestTelemetry otel;
  private final InMemoryFcm fakeDevices = new InMemoryFcm();

  @BeforeEach
  void start() throws Exception {
    otel = new TestTelemetry();
    stores.template(
        new MessageTemplate(
            UUID.randomUUID(), "INCIDENT_STATUS", "es", 1, "Incidencia", "Estado {{status}}"));
    Policy direct =
        new Policy() {
          @Override
          public <T> T execute(Supplier<T> operation) {
            return operation.get();
          }
        };
    var clock = Clock.systemUTC();
    var service =
        new NotificationGrpcService(
            new RequestNotificationService(stores, stores, stores, direct, clock),
            new InboxQueryService(stores, direct, clock),
            new MarkReadService(stores, stores, direct, clock),
            new ec.gob.sumak.notification.application.TelegramDestinationService(
                stores, new InMemoryDestinations(), stores, direct),
            new ec.gob.sumak.notification.application.TelegramLinkService(
                stores,
                new ec.gob.sumak.notification.application.InMemoryLinkTokens(),
                new InMemoryDestinations(),
                message ->
                    new ec.gob.sumak.notification.application.port.TelegramDispatcher.Attempt(
                        ec.gob.sumak.notification.application.port.TelegramDispatcher.Outcome.SENT,
                        null),
                Runnable::run,
                direct,
                clock,
                "SumakLocalBot"),
            new ec.gob.sumak.notification.application.DeviceDestinationService(
                stores, fakeDevices, stores, direct),
            otel.telemetry);
    String name = "notification-" + UUID.randomUUID();
    server =
        InProcessServerBuilder.forName(name)
            .directExecutor()
            .addService(
                ServerInterceptors.intercept(service, new ServiceCredentialInterceptor(TOKEN)))
            .build()
            .start();
    channel = InProcessChannelBuilder.forName(name).directExecutor().build();
  }

  @AfterEach
  void stop() {
    channel.shutdownNow();
    server.shutdownNow();
    otel.close();
  }

  private NotificationServiceGrpc.NotificationServiceBlockingStub stub(String token) {
    var stub = NotificationServiceGrpc.newBlockingStub(channel);
    return token == null ? stub : stub.withCallCredentials(bearer(token));
  }

  private static CallCredentials bearer(String token) {
    return new CallCredentials() {
      @Override
      public void applyRequestMetadata(
          RequestInfo requestInfo, Executor appExecutor, MetadataApplier applier) {
        var headers = new Metadata();
        headers.put(ServiceCredentialInterceptor.AUTHORIZATION, "Bearer " + token);
        applier.apply(headers);
      }
    };
  }

  private RequestNotificationRequest.Builder request(UUID event, UUID command, String status) {
    return RequestNotificationRequest.newBuilder()
        .setTemplateCode("INCIDENT_STATUS")
        .setRecipientRef(recipient.toString())
        .setEventRef(event.toString())
        .setCommandId(command.toString())
        .putAllowedVariables("status", status);
  }

  private static void assertFailure(
      org.assertj.core.api.ThrowableAssert.ThrowingCallable call, Status.Code code, String reason) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            failure -> {
              assertThat(failure.getStatus().getCode()).isEqualTo(code);
              assertThat(StatusProto.fromThrowable(failure).getMessage()).isEqualTo(reason);
            });
  }

  @Test
  void requestListReadAndCountWorkEndToEnd() {
    var created =
        stub(TOKEN)
            .requestNotification(request(UUID.randomUUID(), UUID.randomUUID(), "CLOSED").build());
    assertThat(created.getStatus()).isEqualTo("CREATED");

    var listed =
        stub(TOKEN)
            .myNotifications(
                MyNotificationsRequest.newBuilder().setRecipientRef(recipient.toString()).build());
    assertThat(listed.getUnreadCount()).isEqualTo(1);
    NotificationItem item = listed.getItems(0);
    assertThat(item.getNotificationId()).isEqualTo(created.getNotificationId());
    assertThat(item.getTitle()).isEqualTo("Incidencia");
    assertThat(item.getBody()).isEqualTo("Estado CLOSED");
    assertThat(item.hasReadAt()).isFalse();

    var read =
        stub(TOKEN)
            .markNotificationRead(
                MarkNotificationReadRequest.newBuilder()
                    .setRecipientRef(recipient.toString())
                    .setNotificationId(created.getNotificationId())
                    .setCommandId(UUID.randomUUID().toString())
                    .build());
    assertThat(read.hasReadAt()).isTrue();
    assertThat(
            stub(TOKEN)
                .countUnread(
                    CountUnreadRequest.newBuilder().setRecipientRef(recipient.toString()).build())
                .getCount())
        .isZero();
  }

  @Test
  void replayedCommandReturnsTheSameNotificationAndConflictIsReported() {
    var event = UUID.randomUUID();
    var command = UUID.randomUUID();
    var first = stub(TOKEN).requestNotification(request(event, command, "A").build());
    var replay = stub(TOKEN).requestNotification(request(event, command, "A").build());

    assertThat(replay.getNotificationId()).isEqualTo(first.getNotificationId());
    assertThat(replay.getStatus()).isEqualTo("DUPLICATE");
    assertFailure(
        () -> stub(TOKEN).requestNotification(request(event, command, "B").build()),
        Status.Code.ALREADY_EXISTS,
        "IDEMPOTENCY_CONFLICT");
  }

  @Test
  void telegramLinkStatusFollowsTheIssuedLinkAndRejectsABadRecipient() {
    var user = UUID.randomUUID().toString();
    var status = GetTelegramLinkStatusRequest.newBuilder().setRecipientRef(user).build();
    assertThat(stub(TOKEN).getTelegramLinkStatus(status).getState()).isEqualTo("NOT_LINKED");
    stub(TOKEN)
        .createTelegramLink(
            CreateTelegramLinkRequest.newBuilder()
                .setRecipientRef(user)
                .setDisplayName("Ana")
                .setCommandId(UUID.randomUUID().toString())
                .build());
    assertThat(stub(TOKEN).getTelegramLinkStatus(status).getState()).isEqualTo("PENDING");
    assertFailure(
        () ->
            stub(TOKEN)
                .getTelegramLinkStatus(
                    GetTelegramLinkStatusRequest.newBuilder().setRecipientRef("bad").build()),
        Status.Code.INVALID_ARGUMENT,
        "INVALID_REQUEST");
  }

  @Test
  void rejectionsUseFixedReasonCodes() {
    assertFailure(
        () ->
            stub(TOKEN)
                .requestNotification(
                    request(UUID.randomUUID(), UUID.randomUUID(), "x")
                        .setTemplateCode("NOPE")
                        .build()),
        Status.Code.NOT_FOUND,
        "TEMPLATE_NOT_FOUND");
    assertFailure(
        () ->
            stub(TOKEN)
                .requestNotification(
                    request(UUID.randomUUID(), UUID.randomUUID(), "x")
                        .setRecipientRef("bad")
                        .build()),
        Status.Code.INVALID_ARGUMENT,
        "INVALID_REQUEST");
    assertFailure(
        () ->
            stub(TOKEN)
                .markNotificationRead(
                    MarkNotificationReadRequest.newBuilder()
                        .setRecipientRef(recipient.toString())
                        .setNotificationId(UUID.randomUUID().toString())
                        .setCommandId(UUID.randomUUID().toString())
                        .build()),
        Status.Code.NOT_FOUND,
        "NOTIFICATION_NOT_FOUND");
  }

  @Test
  void storeOutageIsUnavailable() {
    stores.failNext(100);
    assertFailure(
        () ->
            stub(TOKEN)
                .countUnread(
                    CountUnreadRequest.newBuilder().setRecipientRef(recipient.toString()).build()),
        Status.Code.UNAVAILABLE,
        "STORE_UNAVAILABLE");
  }

  private static final String FCM_TOKEN = "synthetic-fcm-token-AAAA1111:BBBB2222";

  private RegisterDeviceRequest.Builder device(String key, String platform, String token) {
    return RegisterDeviceRequest.newBuilder()
        .setRecipientRef(recipient.toString())
        .setDeviceKey(key)
        .setPlatform(platform)
        .setFcmToken(token)
        .setCommandId(UUID.randomUUID().toString());
  }

  @Test
  void registerAndRevokeDeviceWorkAndNeverEchoTheToken() {
    var registered = stub(TOKEN).registerDevice(device("device-key-1", "WEB", FCM_TOKEN).build());
    assertThat(registered.getStatus()).isEqualTo("REGISTERED");
    assertThat(registered.toString()).doesNotContain(FCM_TOKEN);
    assertThat(fakeDevices.activeDeviceIds(recipient)).hasSize(1);

    var revoke =
        RevokeDeviceRequest.newBuilder()
            .setRecipientRef(recipient.toString())
            .setDeviceKey("device-key-1")
            .build();
    assertThat(stub(TOKEN).revokeDevice(revoke).getStatus()).isEqualTo("REVOKED");
    assertThat(stub(TOKEN).revokeDevice(revoke).getStatus()).isEqualTo("NOT_REGISTERED");
    assertThat(fakeDevices.activeDeviceIds(recipient)).isEmpty();
  }

  @Test
  void invalidDevicesAreRejectedWithoutEchoingTheToken() {
    try (var logs = new LogCapture()) {
      assertFailure(
          () -> stub(TOKEN).registerDevice(device("bad key!", "WEB", FCM_TOKEN).build()),
          Status.Code.INVALID_ARGUMENT,
          "INVALID_REQUEST");
      assertFailure(
          () -> stub(TOKEN).registerDevice(device("device-key-1", "PALM", FCM_TOKEN).build()),
          Status.Code.INVALID_ARGUMENT,
          "INVALID_REQUEST");
      assertFailure(
          () -> stub(TOKEN).registerDevice(device("device-key-1", "WEB", "short").build()),
          Status.Code.INVALID_ARGUMENT,
          "INVALID_REQUEST");
      assertFailure(
          () ->
              stub(TOKEN)
                  .revokeDevice(
                      RevokeDeviceRequest.newBuilder()
                          .setRecipientRef("bad")
                          .setDeviceKey("device-key-1")
                          .build()),
          Status.Code.INVALID_ARGUMENT,
          "INVALID_REQUEST");
      assertThat(logs.output()).doesNotContain(FCM_TOKEN).doesNotContain("bad key!");
    }
    assertThat(fakeDevices.activeDeviceIds(recipient)).isEmpty();
  }

  @Test
  void callsWithoutOrWithWrongCredentialAreRejected() {
    var count = CountUnreadRequest.newBuilder().setRecipientRef(recipient.toString()).build();
    for (String token : new String[] {null, "wrong"}) {
      assertThatThrownBy(() -> stub(token).countUnread(count))
          .isInstanceOfSatisfying(
              StatusRuntimeException.class,
              failure ->
                  assertThat(failure.getStatus().getCode()).isEqualTo(Status.Code.UNAUTHENTICATED));
    }
  }

  @Test
  void responsesExposeNoContactOrPersonalFields() {
    var fields =
        NotificationItem.getDescriptor().getFields().stream()
            .map(FieldDescriptor::getName)
            .toList();
    assertThat(fields)
        .containsExactlyInAnyOrder(
            "notification_id", "template_code", "title", "body", "created_at", "read_at");
  }

  @Test
  void logsAndSpansNeverContainReferencesOrVariableValues() {
    try (var logs = new LogCapture()) {
      var created =
          stub(TOKEN)
              .requestNotification(
                  request(UUID.randomUUID(), UUID.randomUUID(), SENSITIVE).build());
      stub(TOKEN)
          .myNotifications(
              MyNotificationsRequest.newBuilder().setRecipientRef(recipient.toString()).build());

      assertThat(logs.output()).contains("\"level\":\"INFO\"").contains("request_notification");
      assertThat(logs.output()).doesNotContain(SENSITIVE).doesNotContain(recipient.toString());
      assertThat(created.getNotificationId()).isNotEmpty();
    }
    var spans = otel.exporter.getFinishedSpanItems();
    assertThat(spans).isNotEmpty();
    for (var span : spans) {
      assertThat(span.getKind()).isEqualTo(SpanKind.SERVER);
      assertThat(span.getName()).startsWith("sumak.notification.v1.NotificationService/");
      assertThat(span.getAttributes().toString())
          .doesNotContain(SENSITIVE)
          .doesNotContain(recipient.toString());
    }
  }

  @Test
  void telemetryHelperIsANoopWithoutObservability() {
    assertThat(NotificationTelemetry.noop()).isNotNull();
  }
}
