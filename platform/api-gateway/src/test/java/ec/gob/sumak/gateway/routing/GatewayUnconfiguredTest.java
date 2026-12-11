package ec.gob.sumak.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.gateway.support.LocalIssuer;
import ec.gob.sumak.gateway.support.RawHttp;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/** Without any environment nothing is routed and no token is accepted. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayUnconfiguredTest {
  @LocalServerPort int port;

  @Test
  void deniesBothOperations() {
    try (var issuer = new LocalIssuer()) {
      String authorization = "Authorization: Bearer " + issuer.accessToken() + "\r\n";

      assertThat(status("/graphql", authorization)).isEqualTo(401);
      assertThat(status("/realms/sumak-test/protocol/openid-connect/token", "")).isEqualTo(401);
    }
  }

  private int status(String target, String headers) {
    return RawHttp.status(RawHttp.send(port, "POST", target, headers, "{}"));
  }
}
