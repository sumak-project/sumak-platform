package ec.gob.sumak.logging.web;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.logging.CorrelationId;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

class CorrelationWebFilterTest {
  private final CorrelationWebFilter filter = new CorrelationWebFilter();
  private final AtomicReference<String> contextId = new AtomicReference<>();
  private final AtomicReference<ServerWebExchange> seen = new AtomicReference<>();

  private final WebFilterChain chain =
      exchange ->
          Mono.deferContextual(
              ctx -> {
                contextId.set(ctx.getOrDefault(CorrelationId.MDC_KEY, null));
                seen.set(exchange);
                return Mono.empty();
              });

  private MockServerWebExchange run(MockServerHttpRequest request) {
    var exchange = MockServerWebExchange.from(request);
    filter.filter(exchange, chain).block();
    return exchange;
  }

  @Test
  void generatesIdWhenHeaderMissing() {
    var exchange = run(MockServerHttpRequest.get("/actuator/health").build());

    String echoed = exchange.getResponse().getHeaders().getFirst(CorrelationId.HEADER);
    assertThat(echoed).isNotBlank();
    assertThat(contextId.get()).isEqualTo(echoed);
    assertThat((String) exchange.getAttribute(CorrelationId.MDC_KEY)).isEqualTo(echoed);
  }

  @Test
  void echoesWellFormedId() {
    var exchange =
        run(MockServerHttpRequest.get("/x").header(CorrelationId.HEADER, "abc-12345_X.9").build());

    assertThat(exchange.getResponse().getHeaders().getFirst(CorrelationId.HEADER))
        .isEqualTo("abc-12345_X.9");
    assertThat(contextId.get()).isEqualTo("abc-12345_X.9");
  }

  @Test
  void replacesMalformedId() {
    var exchange =
        run(
            MockServerHttpRequest.get("/x")
                .header(CorrelationId.HEADER, "bad id with spaces")
                .build());

    String echoed = exchange.getResponse().getHeaders().getFirst(CorrelationId.HEADER);
    assertThat(echoed).isNotEqualTo("bad id with spaces").matches("[A-Za-z0-9._-]{8,64}");
  }

  @Test
  void doesNotTouchAuthorizationOrOtherHeaders() {
    var exchange =
        run(
            MockServerHttpRequest.post("/x")
                .header("Authorization", "Bearer secret-token")
                .body("payload"));

    assertThat(seen.get().getRequest().getHeaders().getFirst("Authorization"))
        .isEqualTo("Bearer secret-token");
    assertThat(exchange.getResponse().getHeaders().headerNames())
        .containsExactly(CorrelationId.HEADER);
  }
}
