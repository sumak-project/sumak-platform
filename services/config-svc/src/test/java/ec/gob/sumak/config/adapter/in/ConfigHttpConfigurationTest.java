package ec.gob.sumak.config.adapter.in;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import org.junit.jupiter.api.Test;
import org.springframework.boot.reactor.netty.NettyReactiveWebServerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.adapter.WebHttpHandlerBuilder;

class ConfigHttpConfigurationTest {

  @Test
  void setsSecurityHeadersOnNotFoundResponseFromRealNettyServer() throws Exception {
    var factory = new NettyReactiveWebServerFactory(0);
    new ConfigHttpConfiguration().noStoreResponses().customize(factory);
    var server =
        factory.getWebServer(
            WebHttpHandlerBuilder.webHandler(
                    exchange -> {
                      exchange.getResponse().setStatusCode(HttpStatus.NOT_FOUND);
                      return exchange.getResponse().setComplete();
                    })
                .build());
    server.start();
    try {
      var response =
          HttpClient.newHttpClient()
              .send(
                  HttpRequest.newBuilder(
                          URI.create("http://localhost:" + server.getPort() + "/missing"))
                      .GET()
                      .build(),
                  BodyHandlers.discarding());

      assertThat(response.statusCode()).isEqualTo(404);
      assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
      assertThat(response.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
      assertThat(response.headers().firstValue("Cross-Origin-Resource-Policy"))
          .contains("same-origin");
    } finally {
      server.stop();
    }
  }

  @Test
  void echoesGeneratedAndValidCorrelationIdFromRealNettyServer() throws Exception {
    var factory = new NettyReactiveWebServerFactory(0);
    var filter = new ConfigHttpConfiguration().correlationWebFilter();
    var server =
        factory.getWebServer(
            WebHttpHandlerBuilder.webHandler(exchange -> exchange.getResponse().setComplete())
                .filter(filter)
                .build());
    server.start();
    try {
      var client = HttpClient.newHttpClient();
      var uri = URI.create("http://localhost:" + server.getPort() + "/actuator/health");

      var generated =
          client.send(HttpRequest.newBuilder(uri).GET().build(), BodyHandlers.discarding());
      assertThat(generated.headers().firstValue("x-correlation-id")).isPresent();

      var echoed =
          client.send(
              HttpRequest.newBuilder(uri).header("x-correlation-id", "req-12345678").GET().build(),
              BodyHandlers.discarding());
      assertThat(echoed.headers().firstValue("x-correlation-id")).contains("req-12345678");
    } finally {
      server.stop();
    }
  }
}
