package ec.gob.sumak.notification.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.contracts.notification.v1.CountUnreadRequest;
import ec.gob.sumak.contracts.notification.v1.CreateTelegramLinkRequest;
import ec.gob.sumak.contracts.notification.v1.LinkTelegramDestinationRequest;
import ec.gob.sumak.contracts.notification.v1.MyNotificationsRequest;
import ec.gob.sumak.contracts.notification.v1.NotificationServiceGrpc;
import ec.gob.sumak.contracts.notification.v1.RequestNotificationRequest;
import ec.gob.sumak.contracts.notification.v1.UnlinkTelegramDestinationRequest;
import ec.gob.sumak.notification.NotificationServiceApplication;
import ec.gob.sumak.notification.adapter.in.NotificationGrpcServer;
import io.grpc.CallCredentials;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import java.util.UUID;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;

/** Boots the real service against PostgreSQL: wiring, runtime role and the gRPC listener. */
class NotificationApplicationBootIT {
  private static PostgreSQLContainer<?> postgres;
  private static ConfigurableApplicationContext context;
  private static ManagedChannel channel;

  @BeforeAll
  static void start() throws Exception {
    postgres = new PostgreSQLContainer<>("postgres:16.16-alpine");
    postgres.start();
    NotificationDatabase.bootstrapRoles(postgres);
    NotificationDatabase.migrate(postgres);
    try (var connection = NotificationDatabase.admin(postgres, NotificationDatabase.DATABASE);
        var statement = connection.createStatement()) {
      statement.execute(
          "INSERT INTO notification_template (id, code, channel, language, version, title, body)"
              + " VALUES ('"
              + UUID.randomUUID()
              + "', 'INCIDENT_STATUS', 'IN_APP', 'es', 1, 'Incidencia', 'Estado {{status}}')");
    }
    context =
        SpringApplication.run(
            NotificationServiceApplication.class,
            "--server.port=0",
            "--sumak.notification.grpc.port=0",
            "--sumak.notification.grpc.service-token=synthetic-boot-token",
            "--sumak.notification.telegram.bot-username=SumakBootBot",
            "--sumak.notification.telegram.inbound.port=0",
            "--sumak.notification.telegram.inbound.credential=synthetic-inbound-credential",
            "--sumak.notification.telegram.inbound.hmac-key=synthetic-inbound-signing-key",
            "--NOTIFICATION_DB_URL="
                + NotificationDatabase.url(postgres, NotificationDatabase.DATABASE),
            "--NOTIFICATION_DB_USERNAME=" + NotificationDatabase.RUNTIME_USER,
            "--NOTIFICATION_DB_PASSWORD=" + NotificationDatabase.RUNTIME_PASSWORD);
    channel =
        NettyChannelBuilder.forAddress(
                "127.0.0.1", context.getBean(NotificationGrpcServer.class).port())
            .usePlaintext()
            .build();
  }

  @AfterAll
  static void stop() {
    channel.shutdownNow();
    context.close();
    postgres.stop();
  }

  private static CallCredentials bearer(String token) {
    return new CallCredentials() {
      @Override
      public void applyRequestMetadata(
          RequestInfo requestInfo, Executor appExecutor, MetadataApplier applier) {
        var headers = new Metadata();
        headers.put(
            Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer " + token);
        applier.apply(headers);
      }
    };
  }

  @Test
  void requestedNotificationIsListedThroughTheRealGrpcListener() {
    var recipient = UUID.randomUUID().toString();
    var stub =
        NotificationServiceGrpc.newBlockingStub(channel)
            .withCallCredentials(bearer("synthetic-boot-token"));

    var created =
        stub.requestNotification(
            RequestNotificationRequest.newBuilder()
                .setTemplateCode("INCIDENT_STATUS")
                .setRecipientRef(recipient)
                .setEventRef(UUID.randomUUID().toString())
                .setCommandId(UUID.randomUUID().toString())
                .putAllowedVariables("status", "RESOLVED")
                .build());
    var listed =
        stub.myNotifications(
            MyNotificationsRequest.newBuilder().setRecipientRef(recipient).build());

    assertThat(created.getStatus()).isEqualTo("CREATED");
    assertThat(listed.getItemsCount()).isEqualTo(1);
    assertThat(listed.getItems(0).getBody()).isEqualTo("Estado RESOLVED");
    assertThat(
            stub.countUnread(CountUnreadRequest.newBuilder().setRecipientRef(recipient).build())
                .getCount())
        .isEqualTo(1);
  }

  @Test
  void telegramDestinationIsLinkedIdempotentlyAndUnlinkedThroughTheRealListener() throws Exception {
    var recipient = UUID.randomUUID().toString();
    var command = UUID.randomUUID().toString();
    var stub =
        NotificationServiceGrpc.newBlockingStub(channel)
            .withCallCredentials(bearer("synthetic-boot-token"));
    var link =
        LinkTelegramDestinationRequest.newBuilder()
            .setRecipientRef(recipient)
            .setPhoneE164("+593990001122")
            .setChatId("424242")
            .setCommandId(command)
            .build();

    assertThat(stub.linkTelegramDestination(link).getStatus()).isEqualTo("LINKED");
    assertThat(stub.linkTelegramDestination(link).getStatus()).isEqualTo("UNCHANGED");
    try (var connection = NotificationDatabase.admin(postgres, NotificationDatabase.DATABASE);
        var statement = connection.createStatement();
        var rows =
            statement.executeQuery(
                "SELECT phone_hash, chat_id, active FROM notification_destination"
                    + " WHERE recipient_ref = '"
                    + recipient
                    + "'")) {
      assertThat(rows.next()).isTrue();
      assertThat(rows.getString("phone_hash")).hasSize(64).doesNotContain("593990001122");
      assertThat(rows.getBoolean("active")).isTrue();
    }
    var unlink = UnlinkTelegramDestinationRequest.newBuilder().setRecipientRef(recipient).build();
    assertThat(stub.unlinkTelegramDestination(unlink).getStatus()).isEqualTo("UNLINKED");
    assertThat(stub.unlinkTelegramDestination(unlink).getStatus()).isEqualTo("NOT_LINKED");
  }

  @Test
  void connectWithTelegramLinksTheChatThroughTheSignedEndpointOnRealPostgres() throws Exception {
    var recipient = UUID.randomUUID().toString();
    var stub =
        NotificationServiceGrpc.newBlockingStub(channel)
            .withCallCredentials(bearer("synthetic-boot-token"));
    var link =
        stub.createTelegramLink(
            CreateTelegramLinkRequest.newBuilder()
                .setRecipientRef(recipient)
                .setDisplayName("Ana Boot")
                .setCommandId(UUID.randomUUID().toString())
                .build());
    assertThat(link.getDeepLink()).startsWith("https://t.me/SumakBootBot?start=");
    var token = link.getDeepLink().substring(link.getDeepLink().indexOf("start=") + 6);
    var body = "{\"token\":\"" + token + "\",\"chatId\":\"515151515\"}";
    var mac = javax.crypto.Mac.getInstance("HmacSHA256");
    mac.init(
        new javax.crypto.spec.SecretKeySpec(
            "synthetic-inbound-signing-key".getBytes(java.nio.charset.StandardCharsets.UTF_8),
            "HmacSHA256"));
    var signature =
        "v1="
            + java.util.HexFormat.of()
                .formatHex(mac.doFinal(body.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    var uri =
        java.net.URI.create(
            "http://127.0.0.1:"
                + context
                    .getBean(ec.gob.sumak.notification.adapter.in.http.TelegramLinkHttpServer.class)
                    .port()
                + "/internal/telegram/link");
    var request =
        java.net.http.HttpRequest.newBuilder(uri)
            .header("X-Sumak-Credential", "synthetic-inbound-credential")
            .header("X-Sumak-Signature", signature)
            .POST(java.net.http.HttpRequest.BodyPublishers.ofString(body))
            .build();
    var client = java.net.http.HttpClient.newHttpClient();
    assertThat(
            client.send(request, java.net.http.HttpResponse.BodyHandlers.ofString()).statusCode())
        .isEqualTo(200);
    assertThat(
            client.send(request, java.net.http.HttpResponse.BodyHandlers.ofString()).statusCode())
        .isEqualTo(200);
    try (var connection = NotificationDatabase.admin(postgres, NotificationDatabase.DATABASE);
        var statement = connection.createStatement()) {
      try (var rows =
          statement.executeQuery(
              "SELECT chat_id, phone_hash, active FROM notification_destination"
                  + " WHERE recipient_ref = '"
                  + recipient
                  + "'")) {
        assertThat(rows.next()).isTrue();
        assertThat(rows.getString("chat_id")).isEqualTo("515151515");
        assertThat(rows.getString("phone_hash")).isNull();
        assertThat(rows.getBoolean("active")).isTrue();
      }
      try (var rows =
          statement.executeQuery(
              "SELECT token_hash, display_name FROM telegram_link_token WHERE recipient_ref = '"
                  + recipient
                  + "'")) {
        assertThat(rows.next()).isTrue();
        assertThat(rows.getString("token_hash")).hasSize(64).isNotEqualTo(token);
      }
    }
  }

  @Test
  void callWithoutCredentialIsRejectedByTheRealListener() {
    var stub = NotificationServiceGrpc.newBlockingStub(channel);
    var request =
        CountUnreadRequest.newBuilder().setRecipientRef(UUID.randomUUID().toString()).build();
    try {
      stub.countUnread(request);
      throw new AssertionError("expected UNAUTHENTICATED");
    } catch (StatusRuntimeException failure) {
      assertThat(failure.getStatus().getCode()).isEqualTo(Status.Code.UNAUTHENTICATED);
    }
  }
}
