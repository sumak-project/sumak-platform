package ec.gob.sumak.bffadmin.graphql;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.protobuf.Timestamp;
import com.nimbusds.jwt.JWTClaimsSet;
import ec.gob.sumak.bffadmin.support.JsonLogCapture;
import ec.gob.sumak.contracts.notification.v1.CreateTelegramLinkRequest;
import ec.gob.sumak.contracts.notification.v1.CreateTelegramLinkResponse;
import ec.gob.sumak.contracts.notification.v1.GetTelegramLinkStatusRequest;
import ec.gob.sumak.contracts.notification.v1.GetTelegramLinkStatusResponse;
import ec.gob.sumak.contracts.notification.v1.RegisterDeviceRequest;
import ec.gob.sumak.contracts.notification.v1.RegisterDeviceResponse;
import ec.gob.sumak.contracts.notification.v1.RevokeDeviceRequest;
import ec.gob.sumak.contracts.notification.v1.RevokeDeviceResponse;
import io.grpc.Status;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Telegram connection through notification-svc: service token, recipient and personalization. */
class NotificationOperationsTest extends ComponentTest {
  private static final String USER_A = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
  private static final String USER_B = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";
  private static final String STATUS = "{ myTelegramLink { state } }";
  private static final String CREATE =
      "mutation($id: ID!) { createTelegramLink(commandId: $id) { deepLink expiresAt } }";
  private static final Map<String, Object> COMMAND = Map.of("id", Operations.COMMAND);

  private static JWTClaimsSet.Builder user(String subject) {
    return syntheticClaims().subject(subject);
  }

  private static JWTClaimsSet.Builder syntheticClaims() {
    return ec.gob.sumak.bffadmin.support.LocalIssuer.accessClaims();
  }

  private String token(JWTClaimsSet.Builder claims) {
    return ISSUER.sign(claims);
  }

  @ParameterizedTest
  @ValueSource(strings = {"LINKED", "PENDING", "NOT_LINKED"})
  void statusIsMappedAndUsesTheServiceTokenAndTheSubject(String state) {
    NOTIFICATION.respond(GetTelegramLinkStatusResponse.newBuilder().setState(state).build());
    String userToken = token(user(USER_A));

    var response = client.post(userToken, STATUS, Map.of());

    assertThat(response.errors()).isEmpty();
    assertThat(response.data()).isEqualTo(Map.of("myTelegramLink", Map.of("state", state)));
    var call = NOTIFICATION.calls().get(0);
    assertThat(call.authorization()).isEqualTo("Bearer " + SERVICE_TOKEN);
    assertThat(call.authorization()).doesNotContain(userToken);
    assertThat(call.remainingMillis()).isBetween(1L, 1_000L);
    var request = (GetTelegramLinkStatusRequest) call.request();
    assertThat(request.getRecipientRef()).isEqualTo(USER_A);
    assertThat(request.getContext().getRequestId()).hasSize(36);
    assertThat(IDENTITY.calls()).isEmpty();
    assertThat(CONFIG.calls()).isEmpty();
  }

  @Test
  void createReturnsTheLinkAndPersonalizesTheNamePerUser() {
    NOTIFICATION.respond(
        CreateTelegramLinkResponse.newBuilder()
            .setDeepLink("https://t.me/synthetic_bot?start=synthetic")
            .setExpiresAt(Timestamp.newBuilder().setSeconds(1_767_225_600L))
            .build());

    var first =
        client.post(
            token(user(USER_A).claim("given_name", "María José").claim("name", "Other Person")),
            CREATE,
            COMMAND);
    client.post(token(user(USER_B).claim("name", "Luis Alberto Pérez")), CREATE, COMMAND).data();
    client.post(token(user(USER_A)), CREATE, COMMAND);

    assertThat(first.errors()).isEmpty();
    assertThat(first.data())
        .isEqualTo(
            Map.of(
                "createTelegramLink",
                Map.of(
                    "deepLink",
                    "https://t.me/synthetic_bot?start=synthetic",
                    "expiresAt",
                    "2026-01-01T00:00:00Z")));
    var calls = NOTIFICATION.calls();
    assertThat(calls).hasSize(3);
    var one = (CreateTelegramLinkRequest) calls.get(0).request();
    var two = (CreateTelegramLinkRequest) calls.get(1).request();
    var three = (CreateTelegramLinkRequest) calls.get(2).request();
    assertThat(one.getDisplayName()).isEqualTo("María");
    assertThat(one.getRecipientRef()).isEqualTo(USER_A);
    assertThat(two.getDisplayName()).isEqualTo("Luis");
    assertThat(two.getRecipientRef()).isEqualTo(USER_B);
    assertThat(three.getDisplayName()).isEqualTo("usuario");
    assertThat(one.getCommandId()).isEqualTo(Operations.COMMAND);
    assertThat(one.getPhoneE164()).isEmpty();
    // The command deadline is longer than the query deadline of this test.
    assertThat(calls.get(0).remainingMillis()).isBetween(1_001L, 5_000L);
  }

  @Test
  void theNameIsSanitizedAndTheNationalIdIsNeverUsed() {
    NOTIFICATION.respond(CreateTelegramLinkResponse.getDefaultInstance());
    String cedula = "1710034065";

    client.post(
        token(
            user(USER_A)
                .claim("preferred_username", cedula)
                .claim("given_name", "<b>Ana</b>;DROP")
                .claim("name", "x")),
        CREATE,
        COMMAND);
    client.post(
        token(user(USER_A).claim("preferred_username", cedula).claim("given_name", "<>;")),
        CREATE,
        COMMAND);
    client.post(token(user(USER_A).claim("given_name", "A".repeat(100))), CREATE, COMMAND);

    var names =
        NOTIFICATION.calls().stream()
            .map(call -> ((CreateTelegramLinkRequest) call.request()).getDisplayName())
            .toList();
    assertThat(names).containsExactly("bAnabDROP", "usuario", "A".repeat(64));
    assertThat(names).noneMatch(name -> name.contains(cedula));
  }

  @Test
  void unauthenticatedNeverReachesTheBackend() {
    client.post(null, STATUS, Map.of()).assertRejected("UNAUTHENTICATED");
    client.post(null, CREATE, COMMAND).assertRejected("UNAUTHENTICATED");

    assertThat(NOTIFICATION.calls()).isEmpty();
  }

  @Test
  void aSubjectThatIsNotAUuidOrACommandThatIsNotIsRejectedWithoutACall() {
    NOTIFICATION.respond(CreateTelegramLinkResponse.getDefaultInstance());

    client.post(ISSUER.accessToken(), STATUS, Map.of()).assertRejected("VALIDATION_FAILED");
    client
        .post(token(user(USER_A)), CREATE, Map.of("id", "not-a-uuid"))
        .assertRejected("VALIDATION_FAILED");

    assertThat(NOTIFICATION.calls()).isEmpty();
  }

  @Test
  void backendFailureIsACodeWithoutDetail() {
    NOTIFICATION.fail(Status.RESOURCE_EXHAUSTED);

    var response = client.post(token(user(USER_A)), CREATE, COMMAND);

    response.assertRejected("RATE_LIMITED");
    assertThat(response.body().toString()).doesNotContain("secret-backend-detail");
  }

  @Test
  void theServiceTokenAndTheUserTokenAreNeverLogged() {
    NOTIFICATION.respond(GetTelegramLinkStatusResponse.newBuilder().setState("LINKED").build());
    String userToken = token(user(USER_A).claim("given_name", "Ana"));
    try (var capture = new JsonLogCapture()) {
      client.post(userToken, STATUS, Map.of()).data();
      client.post(userToken, CREATE, COMMAND);

      assertThat(capture.output())
          .contains("notification")
          .doesNotContain(SERVICE_TOKEN)
          .doesNotContain(userToken)
          .doesNotContain(USER_A);
    }
  }

  private static final String REGISTER =
      "mutation($id: ID!, $key: String!, $token: String!) { registerMyDevice(commandId: $id,"
          + " deviceKey: $key, platform: WEB, fcmToken: $token) { status } }";
  private static final String REVOKE =
      "mutation($key: String!) { revokeMyDevice(deviceKey: $key) { status } }";
  private static final String FCM_TOKEN = "synthetic-fcm-token-never-log-0123456789";

  @ParameterizedTest
  @ValueSource(strings = {"REGISTERED", "UNCHANGED"})
  void registerForwardsTheSubjectAndTheDeviceWithTheServiceToken(String status) {
    NOTIFICATION.respond(RegisterDeviceResponse.newBuilder().setStatus(status).build());
    String userToken = token(user(USER_A));

    var response =
        client.post(
            userToken,
            REGISTER,
            Map.of("id", Operations.COMMAND, "key", "web-abcdef12", "token", FCM_TOKEN));

    assertThat(response.errors()).isEmpty();
    assertThat(response.data()).isEqualTo(Map.of("registerMyDevice", Map.of("status", status)));
    var call = NOTIFICATION.calls().get(0);
    assertThat(call.authorization()).isEqualTo("Bearer " + SERVICE_TOKEN);
    var request = (RegisterDeviceRequest) call.request();
    assertThat(request.getRecipientRef()).isEqualTo(USER_A);
    assertThat(request.getDeviceKey()).isEqualTo("web-abcdef12");
    assertThat(request.getPlatform()).isEqualTo("WEB");
    assertThat(request.getFcmToken()).isEqualTo(FCM_TOKEN);
    assertThat(request.getCommandId()).isEqualTo(Operations.COMMAND);
  }

  @Test
  void revokeForwardsTheSubjectAndTheDevice() {
    NOTIFICATION.respond(RevokeDeviceResponse.newBuilder().setStatus("REVOKED").build());

    var response = client.post(token(user(USER_B)), REVOKE, Map.of("key", "web-abcdef12"));

    assertThat(response.errors()).isEmpty();
    assertThat(response.data()).isEqualTo(Map.of("revokeMyDevice", Map.of("status", "REVOKED")));
    var request = (RevokeDeviceRequest) NOTIFICATION.calls().get(0).request();
    assertThat(request.getRecipientRef()).isEqualTo(USER_B);
    assertThat(request.getDeviceKey()).isEqualTo("web-abcdef12");
  }

  @Test
  void deviceOperationsRejectUnauthenticatedAndBadCommandsWithoutACall() {
    NOTIFICATION.respond(RegisterDeviceResponse.getDefaultInstance());
    var args =
        Map.<String, Object>of("id", Operations.COMMAND, "key", "web-abcdef12", "token", FCM_TOKEN);

    client.post(null, REGISTER, args).assertRejected("UNAUTHENTICATED");
    client.post(null, REVOKE, Map.of("key", "web-abcdef12")).assertRejected("UNAUTHENTICATED");
    client
        .post(
            token(user(USER_A)),
            REGISTER,
            Map.of("id", "not-a-uuid", "key", "web-abcdef12", "token", FCM_TOKEN))
        .assertRejected("VALIDATION_FAILED");

    assertThat(NOTIFICATION.calls()).isEmpty();
  }

  @Test
  void theFcmTokenIsNeverLogged() {
    NOTIFICATION.respond(RegisterDeviceResponse.newBuilder().setStatus("REGISTERED").build());
    try (var capture = new JsonLogCapture()) {
      client
          .post(
              token(user(USER_A)),
              REGISTER,
              Map.of("id", Operations.COMMAND, "key", "web-abcdef12", "token", FCM_TOKEN))
          .data();

      assertThat(capture.output()).contains("REGISTER_DEVICE").doesNotContain(FCM_TOKEN);
    }
  }
}
