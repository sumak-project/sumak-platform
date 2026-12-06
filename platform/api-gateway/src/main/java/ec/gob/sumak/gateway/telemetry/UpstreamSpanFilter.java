package ec.gob.sumak.gateway.telemetry;

import io.opentelemetry.api.trace.Span;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Opens a client span around the call to the routed upstream, just before the HTTP client sends.
 * The header filter reads it from the exchange to inject {@code traceparent}. The span is named by
 * the fixed route id; the upstream URL is never an attribute.
 */
@Component
class UpstreamSpanFilter implements GlobalFilter, Ordered {
  private static final Logger LOG = LoggerFactory.getLogger(UpstreamSpanFilter.class);

  private final GatewayTelemetry telemetry;

  UpstreamSpanFilter(GatewayTelemetry telemetry) {
    this.telemetry = telemetry;
  }

  @Override
  public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
    Span parent = exchange.getAttribute(GatewayTelemetry.SERVER_SPAN_ATTRIBUTE);
    Route route = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
    if (parent == null || route == null) {
      return chain.filter(exchange);
    }
    Span span =
        telemetry.startClient(parent, route.getId(), exchange.getRequest().getMethod().name());
    exchange.getAttributes().put(GatewayTelemetry.CLIENT_SPAN_ATTRIBUTE, span);
    LOG.debug("upstream span started route={}", route.getId());
    return chain
        .filter(exchange)
        .doOnError(
            failure -> {
              span.setAttribute("error.type", failure.getClass().getSimpleName());
              span.setStatus(io.opentelemetry.api.trace.StatusCode.ERROR);
              LOG.warn(
                  "upstream call failed route={} cause={}",
                  route.getId(),
                  failure.getClass().getSimpleName());
            })
        .doFinally(
            signal -> {
              var status = exchange.getResponse().getStatusCode();
              if (status != null) {
                GatewayTelemetry.finish(span, status.value(), null);
              }
              span.end();
            });
  }

  @Override
  public int getOrder() {
    // Just before the Netty routing filter, which sends the request.
    return Ordered.LOWEST_PRECEDENCE - 1;
  }
}
