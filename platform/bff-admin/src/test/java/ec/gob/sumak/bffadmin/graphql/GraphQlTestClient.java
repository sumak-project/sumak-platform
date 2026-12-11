package ec.gob.sumak.bffadmin.graphql;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

/** GraphQL over real HTTP. */
final class GraphQlTestClient {
  private final WebTestClient http;

  GraphQlTestClient(int port) {
    http =
        WebTestClient.bindToServer()
            .baseUrl("http://localhost:" + port)
            .responseTimeout(Duration.ofSeconds(15))
            .build();
  }

  WebTestClient http() {
    return http;
  }

  Response post(String token, String document, Map<String, Object> variables) {
    var request = http.post().uri("/graphql").contentType(MediaType.APPLICATION_JSON);
    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }
    var body =
        request
            .bodyValue(Map.of("query", document, "variables", variables))
            .exchange()
            .expectStatus()
            .isOk()
            .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
            .returnResult()
            .getResponseBody();
    return new Response(body);
  }

  record Response(Map<String, Object> body) {
    @SuppressWarnings("unchecked")
    Map<String, Object> data() {
      return (Map<String, Object>) body.get("data");
    }

    @SuppressWarnings("unchecked")
    List<Map<String, Object>> errors() {
      return (List<Map<String, Object>>) body.getOrDefault("errors", List.of());
    }

    /** Asserts errors carry one code only and nothing but the code and an optional path. */
    void assertRejected(String code) {
      assertThat(data()).isNull();
      assertThat(errors()).isNotEmpty();
      assertThat(errors())
          .allSatisfy(
              error -> {
                assertThat(error.get("message")).isEqualTo(code);
                assertThat(error.get("extensions")).isEqualTo(Map.of("code", code));
                assertThat(error.keySet()).isSubsetOf("message", "extensions", "path", "locations");
              });
    }
  }
}
