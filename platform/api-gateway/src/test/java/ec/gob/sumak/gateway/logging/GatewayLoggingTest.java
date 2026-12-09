package ec.gob.sumak.gateway.logging;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.gateway.support.FakeUpstream;
import ec.gob.sumak.gateway.support.LocalIssuer;
import ec.gob.sumak.gateway.support.LogCapture;
import ec.gob.sumak.gateway.support.RawHttp;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Standard fields, correlation propagation and absence of sensitive data in the gateway logs. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayLoggingTest {
  private static final String TOKEN_PATH = "/realms/sumak-test/protocol/openid-connect/token";
  private static final Pattern UUID_FORMAT = Pattern.compile("[0-9a-f-]{36}");
  private static final LocalIssuer ISSUER = new LocalIssuer();
  private static final FakeUpstream BFF = new FakeUpstream("bff");

  @LocalServerPort int port;
  private LogCapture logs;

  @DynamicPropertySource
  static void environment(DynamicPropertyRegistry registry) {
    registry.add("GATEWAY_BFF_ADMIN_URI", BFF::uri);
    // Loopback port 1 has no listener: a token request ends in 502.
    registry.add("GATEWAY_KEYCLOAK_URI", () -> "http://127.0.0.1:1");
    registry.add("GATEWAY_KEYCLOAK_REALM", () -> "sumak-test");
    registry.add("GATEWAY_OIDC_ISSUER", () -> LocalIssuer.ISSUER);
    registry.add("GATEWAY_OIDC_AUDIENCE", () -> LocalIssuer.AUDIENCE);
    registry.add("GATEWAY_OIDC_JWKS_URI", () -> ISSUER.jwksUri().toString());
    registry.add("GATEWAY_OIDC_ALLOW_HTTP_JWKS", () -> "true");
  }

  @AfterAll
  static void stop() {
    ISSUER.close();
    BFF.close();
  }

  @BeforeEach
  void capture() {
    BFF.reset();
    logs = new LogCapture();
  }

  @AfterEach
  void release() {
    logs.close();
  }

  @Test
  void keepsAWellFormedInboundIdReturnsItAndForwardsItDownstream() {
    String id = "inbound-corr-12345";

    String response = graphql(accessToken(), id);

    assertThat(RawHttp.status(response)).isEqualTo(200);
    assertThat(response.toLowerCase()).contains("x-correlation-id: " + id);
    assertThat(BFF.requests()).hasSize(1);
    assertThat(BFF.requests().getFirst().headers().get("X-Correlation-Id")).containsExactly(id);
    assertThat(lines("\"operation\":\"graphql\""))
        .hasSize(2)
        .allSatisfy(line -> assertThat(line).contains("\"correlation_id\":\"" + id + "\""));
  }

  @Test
  void generatesAnIdForAMalformedOrMissingOneAndNeverEchoesTheMalformedText() {
    String malformed = "bad id\\\"; drop";

    String response = graphql(accessToken(), malformed);
    String missing = graphql(accessToken(), null);

    for (String reply : List.of(response, missing)) {
      assertThat(RawHttp.status(reply)).isEqualTo(200);
      assertThat(headerValue(reply)).matches(UUID_FORMAT);
    }
    assertThat(BFF.requests()).hasSize(2);
    assertThat(BFF.requests().get(0).headers().getFirst("X-Correlation-Id"))
        .isEqualTo(headerValue(response));
    assertThat(logs.output()).doesNotContain("drop");
  }

  @Test
  void logsStartAndEndWithTheStandardFields() {
    graphql(accessToken(), "fields-corr-12345");

    var lines = lines("fields-corr-12345");
    assertThat(lines).hasSize(2);
    assertThat(lines.get(0))
        .contains(
            "\"level\":\"INFO\"",
            "\"service\":\"api-gateway\"",
            "\"environment\":\"dev\"",
            "\"message\":\"request started method=POST\"",
            "\"operation\":\"graphql\"");
    assertThat(lines.get(1))
        .contains(
            "\"level\":\"INFO\"",
            "\"message\":\"request completed status=200\"",
            "\"operation\":\"graphql\"")
        .containsPattern("\"duration_ms\":\"\\d+\"");
  }

  @Test
  void logsAnAuthenticationRejectionAsWarnWithAnErrorCodeAndReturnsTheId() {
    String response =
        RawHttp.send(
            port,
            "POST",
            "/graphql",
            "X-Correlation-Id: reject-corr-12345\r\nAuthorization: Bearer not-a-token\r\n",
            "{}");

    assertThat(RawHttp.status(response)).isEqualTo(401);
    assertThat(response.toLowerCase()).contains("x-correlation-id: reject-corr-12345");
    assertThat(lines("reject-corr-12345").getLast())
        .contains(
            "\"level\":\"WARN\"", "\"error_code\":\"AUTH_REJECTED\"", "\"operation\":\"graphql\"");
    assertThat(BFF.requests()).isEmpty();
  }

  @Test
  void logsAnUpstreamFailureAsErrorWithOneErrorCodeAndKeepsTheIdOnTheEmptyAnswer() {
    String response =
        RawHttp.send(port, "POST", TOKEN_PATH, "X-Correlation-Id: fail-corr-12345\r\n", "a=b");

    assertThat(RawHttp.status(response)).isEqualTo(502);
    assertThat(response.toLowerCase()).contains("x-correlation-id: fail-corr-12345");
    var lines = lines("fail-corr-12345");
    assertThat(lines)
        .filteredOn(line -> line.contains("\"level\":\"ERROR\""))
        .singleElement()
        .satisfies(
            line ->
                assertThat(line)
                    .contains("\"error_code\":\"UPSTREAM_UNREACHABLE\"")
                    .doesNotContain("127.0.0.1"));
  }

  @Test
  void neverLogsTokensCredentialsQuerySignaturesOrIdentityNumbers() {
    String token = accessToken();
    String cedula = "17" + "10034065";
    String signature = "X-Amz-Signature" + "=" + "0123456789abcdef0123456789abcdef";
    String secret = "pass" + "word" + "=" + "synthetic-value-1";

    RawHttp.send(
        port,
        "POST",
        "/graphql?cedula=" + cedula + "&" + signature,
        "Authorization: Bearer "
            + token
            + "\r\nX-Correlation-Id: sens-corr-12345\r\n"
            + "Cookie: "
            + secret
            + "\r\n",
        "{\"query\":\"{x}\",\"" + secret + "\":\"" + cedula + "\"}");
    RawHttp.send(
        port, "POST", "/other?" + signature, "Authorization: Bearer " + token + "\r\n", "");
    RawHttp.send(port, "POST", TOKEN_PATH, "", secret);

    assertThat(logs.output())
        .isNotBlank()
        .doesNotContain(token)
        .doesNotContain(token.substring(0, token.indexOf('.')))
        .doesNotContain(cedula)
        .doesNotContain(signature)
        .doesNotContain("0123456789abcdef")
        .doesNotContain(secret)
        .doesNotContain("synthetic-value-1")
        .doesNotContainIgnoringCase("bearer")
        .doesNotContain("/graphql")
        .doesNotContain("/realms");
  }

  private List<String> lines(String fragment) {
    return logs.lines().stream().filter(line -> line.contains(fragment)).toList();
  }

  private String accessToken() {
    return ISSUER.accessToken();
  }

  private String graphql(String token, String correlationId) {
    return RawHttp.send(
        port,
        "POST",
        "/graphql",
        "Content-Type: application/json\r\nAuthorization: Bearer "
            + token
            + "\r\n"
            + (correlationId == null ? "" : "X-Correlation-Id: " + correlationId + "\r\n"),
        "{\"query\":\"{x}\"}");
  }

  private static String headerValue(String response) {
    for (String line : response.split("\r\n")) {
      if (line.toLowerCase().startsWith("x-correlation-id:")) {
        return line.substring(line.indexOf(':') + 1).trim();
      }
    }
    return "";
  }
}
