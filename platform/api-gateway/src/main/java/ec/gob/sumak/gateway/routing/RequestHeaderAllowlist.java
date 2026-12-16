package ec.gob.sumak.gateway.routing;

import ec.gob.sumak.gateway.logging.GatewayLogs;
import ec.gob.sumak.gateway.telemetry.GatewayTelemetry;
import ec.gob.sumak.logging.CorrelationId;
import io.opentelemetry.api.trace.Span;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.cloud.gateway.filter.headers.HttpHeadersFilter;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

/**
 * Only these client headers reach an upstream. Forwarding, client address, cookie and any other
 * header is dropped, except QA login cookies and the resolved correlation id. Runs last, so no
 * earlier filter can add one. Also writes the W3C {@code traceparent} of the gateway's own upstream
 * span; a client supplied {@code traceparent} or {@code tracestate} is dropped like any other
 * header.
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

  private final GatewayTelemetry telemetry;
  private final PublicRoutes routes;
  private static final Pattern LOGIN_COOKIE =
      Pattern.compile(
          "(?:AUTH_SESSION_ID|KC_RESTART|KEYCLOAK_SESSION|KEYCLOAK_IDENTITY|KC_AUTH_SESSION_HASH|KC_STATE_CHECKER)(?:_LEGACY)?=[A-Za-z0-9._~+/=-]+");

  RequestHeaderAllowlist(GatewayTelemetry telemetry, PublicRoutes routes) {
    this.telemetry = telemetry;
    this.routes = routes;
  }

  @Override
  public HttpHeaders filter(HttpHeaders input, ServerWebExchange exchange) {
    var forwarded = new HttpHeaders();
    Route route = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
    boolean browser = route != null && "keycloak-browser".equals(route.getId());
    if (browser
        && routes.isBrowserOidc(exchange)
        && !exchange.getRequest().getURI().getRawPath().startsWith("/resources/")) {
      var cookies = new java.util.StringJoiner("; ");
      for (String header : input.getOrEmpty(HttpHeaders.COOKIE)) {
        for (String pair : header.split(";")) {
          String cookie = pair.trim();
          if (LOGIN_COOKIE.matcher(cookie).matches()) cookies.add(cookie);
        }
      }
      if (cookies.length() > 0) forwarded.set(HttpHeaders.COOKIE, cookies.toString());
    }
    for (String name : ALLOWED) {
      if (browser && HttpHeaders.AUTHORIZATION.equals(name)) continue;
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
    Span span = exchange.getAttribute(GatewayTelemetry.CLIENT_SPAN_ATTRIBUTE);
    if (span == null) {
      span = exchange.getAttribute(GatewayTelemetry.SERVER_SPAN_ATTRIBUTE);
    }
    if (span != null) {
      telemetry.inject(span, forwarded);
    }
    return forwarded;
  }

  @Override
  public int getOrder() {
    return Ordered.LOWEST_PRECEDENCE;
  }
}
