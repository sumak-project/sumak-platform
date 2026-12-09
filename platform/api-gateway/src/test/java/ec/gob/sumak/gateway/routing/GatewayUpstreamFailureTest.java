package ec.gob.sumak.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.gateway.support.LocalIssuer;
import ec.gob.sumak.gateway.support.RawHttp;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/** Unreachable upstream and key set: loopback port 1 has no listener. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "GATEWAY_KEYCLOAK_URI=http://127.0.0.1:1",
      "GATEWAY_KEYCLOAK_REALM=sumak-test",
      "GATEWAY_OIDC_ISSUER=" + LocalIssuer.ISSUER,
      "GATEWAY_OIDC_AUDIENCE=" + LocalIssuer.AUDIENCE,
      "GATEWAY_OIDC_JWKS_URI=http://127.0.0.1:1/jwks",
      "GATEWAY_OIDC_ALLOW_HTTP_JWKS=true"
    })
class GatewayUpstreamFailureTest {
  @LocalServerPort int port;

  @Test
  void answersAnUnreachableUpstreamWithAnEmptyBadGateway() {
    String response =
        RawHttp.send(port, "POST", "/realms/sumak-test/protocol/openid-connect/token", "", "a=b");

    assertThat(RawHttp.status(response)).isEqualTo(502);
    assertThat(response).endsWith("\r\n\r\n").doesNotContain("127.0.0.1");
  }

  @Test
  void failsClosedWhenTheKeySetCannotBeRead() {
    try (var issuer = new LocalIssuer()) {
      String response =
          RawHttp.send(
              port,
              "POST",
              "/graphql",
              "Authorization: Bearer " + issuer.accessToken() + "\r\n",
              "{}");

      assertThat(RawHttp.status(response)).isEqualTo(503);
      assertThat(response).endsWith("\r\n\r\n");
    }
  }
}
