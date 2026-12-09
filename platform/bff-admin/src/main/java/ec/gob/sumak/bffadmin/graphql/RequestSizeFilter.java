package ec.gob.sumak.bffadmin.graphql;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Rejects oversized request bodies with {@code 413}, declared or streamed. */
@Component
class RequestSizeFilter implements WebFilter {
  private final long maxBytes;

  RequestSizeFilter(@Value("${sumak.bff-admin.graphql.max-request-bytes}") long maxBytes) {
    this.maxBytes = maxBytes;
  }

  @Override
  public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
    if (exchange.getRequest().getHeaders().getContentLength() > maxBytes) {
      exchange.getResponse().setStatusCode(HttpStatus.CONTENT_TOO_LARGE);
      return exchange.getResponse().setComplete();
    }
    ServerHttpRequest limited =
        new ServerHttpRequestDecorator(exchange.getRequest()) {
          @Override
          public Flux<DataBuffer> getBody() {
            return limit(super.getBody());
          }
        };
    return chain.filter(exchange.mutate().request(limited).build());
  }

  private Flux<DataBuffer> limit(Flux<DataBuffer> body) {
    return Flux.defer(
        () -> {
          long[] received = {0};
          return body.handle(
              (buffer, sink) -> {
                received[0] += buffer.readableByteCount();
                if (received[0] > maxBytes) {
                  DataBufferUtils.release(buffer);
                  sink.error(
                      new org.springframework.web.server.ResponseStatusException(
                          HttpStatus.CONTENT_TOO_LARGE));
                } else {
                  sink.next(buffer);
                }
              });
        });
  }
}
