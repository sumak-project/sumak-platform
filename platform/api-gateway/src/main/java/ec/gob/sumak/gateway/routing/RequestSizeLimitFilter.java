package ec.gob.sumak.gateway.routing;

import ec.gob.sumak.gateway.logging.GatewayLogs;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Rejects oversized bodies of routed requests with {@code 413}, declared or streamed, before the
 * upstream is called. The body is small, so it is read completely first; a body that does not
 * arrive within the response timeout gets {@code 408}. Runs after authentication.
 */
@Component
class RequestSizeLimitFilter implements GlobalFilter, Ordered {
  private static final Logger LOG = LoggerFactory.getLogger(RequestSizeLimitFilter.class);

  private final int maxBytes;
  private final Duration readTimeout;

  RequestSizeLimitFilter(
      @Value("${sumak.gateway.max-request-bytes}") int maxBytes,
      @Value("${spring.cloud.gateway.server.webflux.httpclient.response-timeout}")
          Duration readTimeout) {
    if (maxBytes <= 0) {
      throw new IllegalArgumentException("max-request-bytes must be positive");
    }
    this.maxBytes = maxBytes;
    this.readTimeout = readTimeout;
  }

  @Override
  public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
    if (exchange.getRequest().getHeaders().getContentLength() > maxBytes) {
      rejected(exchange, "REQUEST_TOO_LARGE");
      return Mono.error(new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE));
    }
    return DataBufferUtils.join(exchange.getRequest().getBody(), maxBytes)
        .map(RequestSizeLimitFilter::drain)
        .defaultIfEmpty(new byte[0])
        .timeout(
            readTimeout,
            Mono.defer(
                () -> {
                  rejected(exchange, "REQUEST_BODY_TIMEOUT");
                  return Mono.error(new ResponseStatusException(HttpStatus.REQUEST_TIMEOUT));
                }))
        .onErrorMap(
            DataBufferLimitException.class,
            tooLarge -> {
              rejected(exchange, "REQUEST_TOO_LARGE");
              return new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE);
            })
        .flatMap(body -> chain.filter(exchange.mutate().request(buffered(exchange, body)).build()));
  }

  @Override
  public int getOrder() {
    return Ordered.HIGHEST_PRECEDENCE;
  }

  private static void rejected(ServerWebExchange exchange, String errorCode) {
    GatewayLogs.log(
        LOG, Level.WARN, exchange, "request_validation", errorCode, null, "request rejected");
  }

  private static byte[] drain(DataBuffer buffer) {
    var bytes = new byte[buffer.readableByteCount()];
    buffer.read(bytes);
    DataBufferUtils.release(buffer);
    return bytes;
  }

  private static ServerHttpRequest buffered(ServerWebExchange exchange, byte[] body) {
    var headers = new HttpHeaders();
    headers.addAll(exchange.getRequest().getHeaders());
    headers.remove(HttpHeaders.TRANSFER_ENCODING);
    headers.setContentLength(body.length);
    return new ServerHttpRequestDecorator(exchange.getRequest()) {
      @Override
      public HttpHeaders getHeaders() {
        return headers;
      }

      @Override
      public Flux<DataBuffer> getBody() {
        return Flux.defer(
            () ->
                body.length == 0
                    ? Flux.empty()
                    : Flux.just(exchange.getResponse().bufferFactory().wrap(body)));
      }
    };
  }
}
