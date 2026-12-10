package ec.gob.sumak.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import ec.gob.sumak.gateway.support.FakeUpstream;
import ec.gob.sumak.gateway.support.LocalIssuer;
import ec.gob.sumak.gateway.support.RawHttp;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Requests over real HTTP against loopback upstreams and a synthetic issuer. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayRoutingTest {
  private static final String TOKEN = "/realms/sumak-test/protocol/openid-connect/token";
  private static final LocalIssuer ISSUER = new LocalIssuer();
  private static final FakeUpstream BFF = new FakeUpstream("bff");
  private static final FakeUpstream KEYCLOAK = new FakeUpstream("keycloak");

  @LocalServerPort int port;

  @DynamicPropertySource
  static void environment(DynamicPropertyRegistry registry) {
    registry.add("GATEWAY_BFF_ADMIN_URI", BFF::uri);
    registry.add("GATEWAY_KEYCLOAK_URI", KEYCLOAK::uri);
    registry.add("GATEWAY_KEYCLOAK_REALM", () -> "sumak-test");
    registry.add("GATEWAY_OIDC_ISSUER", () -> LocalIssuer.ISSUER);
    registry.add("GATEWAY_OIDC_AUDIENCE", () -> LocalIssuer.AUDIENCE);
    registry.add("GATEWAY_OIDC_JWKS_URI", () -> ISSUER.jwksUri().toString());
    registry.add("GATEWAY_OIDC_ALLOW_HTTP_JWKS", () -> "true");
    registry.add("GATEWAY_RESPONSE_TIMEOUT", () -> "PT1S");
  }

  @AfterAll
  static void stop() {
    ISSUER.close();
    BFF.close();
    KEYCLOAK.close();
  }

  @BeforeEach
  void reset() {
    BFF.reset();
    KEYCLOAK.reset();
  }

  @Test
  void forwardsAnAuthenticatedGraphqlRequestWithItsAuthorizationUnchanged() {
    String authorization = "Bearer " + ISSUER.accessToken();

    String response = graphql(authorization, "{\"query\":\"{x}\"}");

    assertThat(RawHttp.status(response)).isEqualTo(200);
    assertThat(response).endsWith("bff");
    assertThat(BFF.requests()).hasSize(1);
    var received = BFF.requests().getFirst();
    assertThat(received.method()).isEqualTo("POST");
    assertThat(received.uri()).isEqualTo("/graphql");
    assertThat(received.headers().get("Authorization")).containsExactly(authorization);
    assertThat(received.body()).asString().isEqualTo("{\"query\":\"{x}\"}");
    assertThat(KEYCLOAK.requests()).isEmpty();
  }

  @Test
  void forwardsTheTokenRequestAnonymously() {
    String response =
        send(
            "POST",
            TOKEN,
            "Content-Type: application/x-www-form-urlencoded\r\n",
            "grant_type=client_credentials");

    assertThat(RawHttp.status(response)).isEqualTo(200);
    assertThat(response).endsWith("keycloak");
    var received = KEYCLOAK.requests().getFirst();
    assertThat(received.uri()).isEqualTo(TOKEN);
    assertThat(received.headers().getFirst("Content-Type"))
        .isEqualTo("application/x-www-form-urlencoded");
    assertThat(received.body()).asString().isEqualTo("grant_type=client_credentials");
    assertThat(BFF.requests()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"Basic c3ludGhldGljOnN5bnRoZXRpYw==", "Bearer not-a-token"})
  void leavesTokenEndpointCredentialsToKeycloak(String authorization) {
    String response = send("POST", TOKEN, "Authorization: " + authorization + "\r\n", "a=b");

    assertThat(RawHttp.status(response)).isEqualTo(200);
    assertThat(KEYCLOAK.requests().getFirst().headers().getFirst("Authorization"))
        .isEqualTo(authorization);
  }

  @Test
  void dropsForwardingAndOtherUnlistedClientHeaders() {
    String spoofed =
        "Forwarded: for=10.0.0.1;host=evil.example\r\n"
            + "X-Forwarded-For: 10.0.0.1\r\n"
            + "X-Forwarded-Host: evil.example\r\n"
            + "X-Forwarded-Proto: https\r\n"
            + "X-Forwarded-Port: 1\r\n"
            + "X-Forwarded-Prefix: /admin\r\n"
            + "X-Real-IP: 10.0.0.1\r\n"
            + "X-Original-URL: /admin\r\n"
            + "Cookie: a=b\r\n"
            + "X-Anything: value\r\n"
            + "traceparent: 00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01\r\n"
            + "tracestate: spoofed=1\r\n";

    send("POST", TOKEN, spoofed, "a=b");

    var headers = KEYCLOAK.requests().getFirst().headers();
    assertThat(headers.keySet())
        .allSatisfy(
            name ->
                assertThat(name.toLowerCase())
                    .isIn(
                        "host",
                        "content-length",
                        "content-type",
                        "accept",
                        "user-agent",
                        "x-correlation-id",
                        // Written by the gateway from its own span, never copied from the client.
                        "traceparent"));
    assertThat(headers.getFirst("Host")).startsWith("localhost:");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/graphql/",
        "//graphql",
        "/graphql;a=b",
        "/graphql?query=x",
        "/graphql%2F",
        "/graphql%00",
        "/%67raphql",
        "/GraphQL",
        "/graphiql",
        "/graphql/schema",
        "/./graphql",
        "/x/../graphql",
        "/health/../graphql",
        "/health/%2e%2e/graphql",
        "/actuator",
        "/actuator/health",
        "/actuator/gateway/routes",
        "/gateway/routes",
        "/env",
        "/admin",
        "/admin/master/console/",
        "/admin/realms",
        "/realms/sumak-test",
        "/realms/sumak-test/.well-known/openid-configuration",
        "/realms/sumak-test/protocol/openid-connect/certs",
        "/realms/sumak-test/protocol/openid-connect/token/",
        "/realms/sumak-test/protocol/openid-connect/token/introspect",
        "/realms/sumak-test/protocol/openid-connect/token?a=b",
        "/realms/sumak-test/protocol/openid-connect/token;a=b",
        "/realms/master/protocol/openid-connect/token",
        "/realms/other/protocol/openid-connect/token",
        "/realms/sumak-test/../master/protocol/openid-connect/token",
        "/realms/sumak-test/%2e%2e/master/protocol/openid-connect/token",
        "/realms/master/%2e%2e/sumak-test/protocol/openid-connect/token",
        "/realms/sumak-test%2f..%2fmaster/protocol/openid-connect/token",
        "/realms/sumak-test/protocol/openid-connect/%74oken",
        "/realms//sumak-test/protocol/openid-connect/token",
        "/realms/sumak-test/protocol/openid-connect/token%2f..%2f..%2fadmin",
        "/realms/sumak-test\\..\\master/protocol/openid-connect/token"
      })
  void deniesEveryOtherPathEvenWithAValidToken(String target) {
    for (String headers : List.of("", "Authorization: Bearer " + ISSUER.accessToken() + "\r\n")) {
      String response = send("POST", target, headers, "a=b");

      assertThat(RawHttp.status(response)).isIn(400, 401, 403, 404);
    }
    assertThat(BFF.requests()).isEmpty();
    assertThat(KEYCLOAK.requests()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"GET", "HEAD", "PUT", "PATCH", "DELETE", "OPTIONS", "TRACE"})
  void deniesEveryOtherMethod(String method) {
    String authorization = "Authorization: Bearer " + ISSUER.accessToken() + "\r\n";
    for (String target : List.of("/graphql", TOKEN)) {
      assertThat(RawHttp.status(send(method, target, authorization, "")))
          .isIn(400, 401, 403, 404, 405);
    }
    assertThat(BFF.requests()).isEmpty();
    assertThat(KEYCLOAK.requests()).isEmpty();
  }

  @Test
  void rejectsInvalidTokensWithoutDetail() {
    var otherKey = LocalIssuer.newKey("synthetic-key");
    Instant past = Instant.now().minusSeconds(600);
    List<String> rejected =
        List.of(
            "not-a-token",
            ISSUER.sign(LocalIssuer.accessClaims().issuer("https://other.example")),
            ISSUER.sign(LocalIssuer.accessClaims().audience("other")),
            ISSUER.sign(LocalIssuer.accessClaims().subject(null)),
            ISSUER.sign(LocalIssuer.accessClaims().expirationTime(Date.from(past))),
            ISSUER.sign(LocalIssuer.accessClaims().expirationTime(null)),
            ISSUER.sign(
                LocalIssuer.accessClaims()
                    .notBeforeTime(Date.from(Instant.now().plusSeconds(600)))),
            ISSUER.sign(LocalIssuer.accessClaims().claim("typ", "ID")),
            LocalIssuer.sign(ISSUER.header().build(), LocalIssuer.accessClaims().build(), otherKey),
            LocalIssuer.sign(
                new JWSHeader.Builder(JWSAlgorithm.PS256).keyID("synthetic-key").build(),
                LocalIssuer.accessClaims().build(),
                otherKey));

    for (String token : rejected) {
      String response = graphql("Bearer " + token, "{}");

      assertThat(RawHttp.status(response)).isEqualTo(401);
      assertThat(response)
          .containsIgnoringCase("WWW-Authenticate: Bearer\r\n")
          .doesNotContain("error_description");
    }
    assertThat(RawHttp.status(send("POST", "/graphql", "", "{}"))).isEqualTo(401);
    assertThat(RawHttp.status(graphql("Basic c3ludGhldGljOnN5bnRoZXRpYw==", "{}"))).isEqualTo(401);
    assertThat(BFF.requests()).isEmpty();
  }

  @Test
  void acceptsAnRfc9068AccessToken() {
    String token =
        LocalIssuer.sign(
            ISSUER.header().type(new JOSEObjectType("at+jwt")).build(),
            LocalIssuer.accessClaims().claim("typ", null).build(),
            ISSUER.signingKey());

    assertThat(RawHttp.status(graphql("Bearer " + token, "{}"))).isEqualTo(200);
  }

  @Test
  void limitsDeclaredAndStreamedBodies() {
    String authorization = "Bearer " + ISSUER.accessToken();
    String exact = "a".repeat(65_536);

    assertThat(RawHttp.status(graphql(authorization, exact))).isEqualTo(200);
    assertThat(BFF.requests().getFirst().body()).hasSize(65_536);
    BFF.reset();
    assertThat(RawHttp.status(graphql(authorization, exact + "a"))).isEqualTo(413);
    assertThat(RawHttp.status(send("POST", TOKEN, "", exact + "a"))).isEqualTo(413);
    String chunked = Integer.toHexString(65_537) + "\r\n" + exact + "a\r\n0\r\n\r\n";
    assertThat(RawHttp.status(send("POST", TOKEN, "Transfer-Encoding: chunked\r\n", chunked)))
        .isEqualTo(413);
    assertThat(BFF.requests()).isEmpty();
    assertThat(KEYCLOAK.requests()).isEmpty();
  }

  @Test
  void forwardsAChunkedBody() {
    send("POST", TOKEN, "Transfer-Encoding: chunked\r\n", "3\r\na=b\r\n0\r\n\r\n");

    assertThat(KEYCLOAK.requests().getFirst().body()).asString().isEqualTo("a=b");
  }

  @Test
  void answersASlowUpstreamWithAnEmptyGatewayTimeout() {
    BFF.delay(2_000);

    String response = graphql("Bearer " + ISSUER.accessToken(), "{}");

    assertThat(RawHttp.status(response)).isEqualTo(504);
    assertThat(response).endsWith("\r\n\r\n");
  }

  private String graphql(String authorization, String body) {
    return send(
        "POST",
        "/graphql",
        "Content-Type: application/json\r\nAuthorization: " + authorization + "\r\n",
        body);
  }

  private String send(String method, String target, String headers, String body) {
    return RawHttp.send(port, method, target, headers, body);
  }
}
