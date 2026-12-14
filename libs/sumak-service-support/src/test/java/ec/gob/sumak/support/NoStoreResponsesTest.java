package ec.gob.sumak.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.netty.http.server.HttpServer;

class NoStoreResponsesTest {
  @Test
  void everyResponseCarriesTheProtectionHeaders() throws Exception {
    var server =
        NoStoreResponses.addTo(HttpServer.create().host("127.0.0.1").port(0))
            .handle((request, response) -> response.sendString(Mono.just("ok")))
            .bindNow();
    try (var client = HttpClient.newHttpClient()) {
      var response =
          client.send(
              HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + "/")).build(),
              HttpResponse.BodyHandlers.ofString());

      assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
      assertThat(response.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
      assertThat(response.headers().firstValue("Cross-Origin-Resource-Policy"))
          .contains("same-origin");
    } finally {
      server.disposeNow();
    }
  }
}
