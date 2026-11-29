package ec.gob.sumak.bffadmin.graphql;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** SCRUM-69: a lowered depth limit and an exact CORS origin. */
@TestPropertySource(
    properties = {
      "sumak.bff-admin.graphql.max-depth=3",
      "spring.graphql.cors.allowed-origins=https://admin.synthetic.example"
    })
class DepthLimitTest extends ComponentTest {

  @Test
  void deeperDocumentsAreRejectedBeforeTheBackend() {
    client
        .post(
            ISSUER.accessToken(), "{ institutionalUsers { edges { node { version } } } }", Map.of())
        .assertRejected("VALIDATION_FAILED");

    assertThat(IDENTITY.calls()).isEmpty();
  }

  @Test
  void onlyTheConfiguredOriginPassesPreflight() {
    preflight("https://admin.synthetic.example")
        .expectStatus()
        .isOk()
        .expectHeader()
        .valueEquals("Access-Control-Allow-Origin", "https://admin.synthetic.example");
    preflight("https://other.synthetic.example").expectStatus().isForbidden();
  }

  private org.springframework.test.web.reactive.server.WebTestClient.ResponseSpec preflight(
      String origin) {
    return client
        .http()
        .options()
        .uri("/graphql")
        .header("Origin", origin)
        .header("Access-Control-Request-Method", "POST")
        .header("Access-Control-Request-Headers", "authorization,content-type")
        .exchange();
  }
}
