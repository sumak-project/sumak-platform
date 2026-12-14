package ec.gob.sumak.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.gateway.support.FakeUpstream;
import ec.gob.sumak.gateway.support.RawHttp;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** QA-only anonymous citizen registration operation through the real gateway HTTP surface. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class QaCitizenRegistrationRoutingTest {
  private static final FakeUpstream BFF = new FakeUpstream("bff");

  private static final String QUERY =
      "mutation RegisterCitizen($input: RegisterCitizenInput!) { registerCitizen(input: $input) }";
  private static final String VARIABLES =
      "{\"input\":{\"commandId\":\"31700000-0000-4000-8000-000000000001\","
          + "\"cedula\":\"9999999902\",\"firstNames\":\"Synthetic Citizen\","
          + "\"lastNames\":\"Example\",\"email\":\"citizen@example.test\","
          + "\"password\":\"SyntheticPass1!\"}}";
  private static final String BODY =
      "{\"query\":\"" + QUERY + "\",\"variables\":" + VARIABLES + "}";

  @LocalServerPort int port;

  @DynamicPropertySource
  static void environment(DynamicPropertyRegistry registry) {
    registry.add("SUMAK_ENV", () -> "qa");
    registry.add("GATEWAY_BFF_ADMIN_URI", BFF::uri);
    registry.add("GATEWAY_KEYCLOAK_URI", () -> "");
    registry.add("GATEWAY_KEYCLOAK_REALM", () -> "");
  }

  @AfterAll
  static void stop() {
    BFF.close();
  }

  @BeforeEach
  void resetUpstream() {
    BFF.reset();
  }

  @Test
  void forwardsExactAnonymousCitizenRegistrationMutationInQa() {
    String response = postGraphql(BODY);

    assertThat(RawHttp.status(response)).isEqualTo(200);
    assertThat(response).endsWith("bff");
    assertThat(BFF.requests()).hasSize(1);
    var received = BFF.requests().getFirst();
    assertThat(received.method()).isEqualTo("POST");
    assertThat(received.uri()).isEqualTo("/graphql");
    assertThat(received.headers().get("Authorization")).isNull();
    assertThat(received.body()).asString().isEqualTo(BODY);
  }

  @Test
  void rejectsMixedStaffAndCitizenRegistrationWithoutForwardingUpstream() {
    String mixedQuery = QUERY + " mutation OtherOperation { registerCitizen(input: $input) }";
    String mixedBody = "{\"query\":\"" + mixedQuery + "\",\"variables\":" + VARIABLES + "}";
    String response = postGraphql(mixedBody);

    assertThat(RawHttp.status(response)).isEqualTo(401);
    assertThat(BFF.requests()).isEmpty();
  }

  private String postGraphql(String body) {
    return RawHttp.send(port, "POST", "/graphql", "Content-Type: application/json\r\n", body);
  }
}
