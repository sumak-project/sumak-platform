package ec.gob.sumak.logging.web;

import ec.gob.sumak.logging.CorrelationId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * WebFlux filter for the {@code x-correlation-id} header (SCRUM-195). It resolves the inbound id
 * ({@link CorrelationId#resolve(String)} replaces missing or malformed values), echoes it on the
 * response before the response is committed, and exposes it downstream through the Reactor Context
 * and the exchange attribute, both under {@link CorrelationId#MDC_KEY}.
 *
 * <p>Only the correlation header is read; no other header (e.g. Authorization), nor the body, is
 * touched or logged. MDC is deliberately not populated here: reactive pipelines hop threads, so a
 * thread-local set in a filter would leak or go missing. Consumers read the id from the Context.
 */
public final class CorrelationWebFilter implements WebFilter, Ordered {
  private static final Logger LOG = LoggerFactory.getLogger(CorrelationWebFilter.class);

  @Override
  public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
    String inbound = exchange.getRequest().getHeaders().getFirst(CorrelationId.HEADER);
    String id = CorrelationId.resolve(inbound);
    if (LOG.isDebugEnabled()) {
      LOG.debug(
          "Correlation id {} for incoming request", id.equals(inbound) ? "accepted" : "generated");
    }
    exchange.getResponse().getHeaders().set(CorrelationId.HEADER, id);
    exchange.getAttributes().put(CorrelationId.MDC_KEY, id);
    return chain.filter(exchange).contextWrite(ctx -> ctx.put(CorrelationId.MDC_KEY, id));
  }

  @Override
  public int getOrder() {
    return Ordered.HIGHEST_PRECEDENCE;
  }
}
