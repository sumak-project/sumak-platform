package ec.gob.sumak.gateway.routing;

import ec.gob.sumak.gateway.logging.GatewayLogs;
import ec.gob.sumak.logging.CorrelationId;
import java.util.List;
import org.springframework.cloud.gateway.filter.headers.HttpHeadersFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

/**
 * Only these client headers reach an upstream. Forwarding, client address, cookie and any other
 * header is dropped, except the resolved {@code x-correlation-id}. Runs last, so no earlier filter
 * can add one.
 */
@Component
class RequestHeaderAllowlist implements HttpHeadersFilter, Ordered {
  private static final List<String> ALLOWED =
      List.of(
          HttpHeaders.AUTHORIZATION,
          HttpHeaders.CONTENT_TYPE,
          HttpHeaders.CONTENT_LENGTH,
          HttpHeaders.ACCEPT,
          HttpHeaders.ACCEPT_ENCODING,
          HttpHeaders.USER_AGENT);

  @Override
  public HttpHeaders filter(HttpHeaders input, ServerWebExchange exchange) {
    var forwarded = new HttpHeaders();
    for (String name : ALLOWED) {
      List<String> values = input.get(name);
      if (values != null) {
        forwarded.addAll(name, values);
      }
    }
    // Never the client's raw value: the gateway forwards the id it resolved for this request.
    String correlationId = GatewayLogs.correlationId(exchange);
    if (correlationId != null) {
      forwarded.set(CorrelationId.HEADER, correlationId);
    }
    return forwarded;
  }

  @Override
  public int getOrder() {
    return Ordered.LOWEST_PRECEDENCE;
  }
}
