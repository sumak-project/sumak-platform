package ec.gob.sumak.gateway.routing;

import ec.gob.sumak.gateway.logging.GatewayLogs;
import ec.gob.sumak.gateway.telemetry.GatewayTelemetry;
import ec.gob.sumak.logging.CorrelationId;
import io.opentelemetry.api.trace.Span;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Entry point of the logging standard. Accepts a well-formed {@code x-correlation-id} or generates
 * one, keeps it for the request, returns it in the response and logs the request start and end with
 * operation and duration. The end is logged when the response is committed, so the duration does
 * not include streaming of a long body. Runs before authentication, so rejections are seen. Neither
 * paths, queries, headers nor bodies are logged.
 *
 * <p>Also opens the request's server span (a new trace; a client {@code traceparent} is ignored at
 * the public edge) before the first log line, so every gateway log of the request carries {@code
 * trace_id} and {@code span_id}. The span ends with the response.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class RequestLoggingFilter implements WebFilter {
  private static final Logger LOG = LoggerFactory.getLogger(RequestLoggingFilter.class);

  private final PublicRoutes routes;
  private final GatewayTelemetry telemetry;

  RequestLoggingFilter(PublicRoutes routes, GatewayTelemetry telemetry) {
    this.routes = routes;
    this.telemetry = telemetry;
  }

  @Override
  public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
    String id =
        CorrelationId.resolve(exchange.getRequest().getHeaders().getFirst(CorrelationId.HEADER));
    exchange.getAttributes().put(GatewayLogs.CORRELATION_ATTRIBUTE, id);
    String operation = operation(exchange);
    boolean probe = "management".equals(operation);
    long started = System.nanoTime();
    Span span = telemetry.startServer(operation, exchange.getRequest().getMethod().name(), id);
    exchange.getAttributes().put(GatewayTelemetry.SERVER_SPAN_ATTRIBUTE, span);
    GatewayLogs.log(
        LOG,
        probe ? Level.DEBUG : Level.INFO,
        exchange,
        operation,
        null,
        null,
        "request started method={}",
        exchange.getRequest().getMethod().name());
    exchange
        .getResponse()
        .beforeCommit(
            () -> {
              exchange.getResponse().getHeaders().set(CorrelationId.HEADER, id);
              completed(exchange, operation, probe, started, span);
              return Mono.empty();
            });
    return chain
        .filter(exchange)
        .doOnError(failure -> span.setAttribute("error.type", failure.getClass().getSimpleName()))
        .doFinally(signal -> span.end());
  }

  private static void completed(
      ServerWebExchange exchange, String operation, boolean probe, long started, Span span) {
    long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    int status =
        exchange.getResponse().getStatusCode() == null
            ? 200
            : exchange.getResponse().getStatusCode().value();
    Level level = probe ? Level.DEBUG : Level.INFO;
    String code = null;
    if (status == 401 || status == 403) {
      level = Level.WARN;
      code = "AUTH_REJECTED";
    } else if (status == 429) {
      level = Level.WARN;
      code = "RATE_LIMITED";
    } else if (status >= 500) {
      // The error handler already logged failures it answered; this is an upstream status.
      boolean logged = exchange.getAttribute(GatewayLogs.FAILURE_LOGGED_ATTRIBUTE) != null;
      level = logged ? Level.INFO : Level.ERROR;
      code = logged ? null : "UPSTREAM_" + status;
    }
    GatewayTelemetry.finish(span, status, code);
    GatewayLogs.log(
        LOG, level, exchange, operation, code, elapsed, "request completed status={}", status);
  }

  /** A fixed name per public operation; never derived from request text. */
  private String operation(ServerWebExchange exchange) {
    if (routes.isGraphql(exchange)) {
      return "graphql";
    }
    if (routes.isToken(exchange)) {
      return "token_exchange";
    }
    if (routes.isBrowserOidc(exchange)) {
      return "browser_oidc";
    }
    var method = exchange.getRequest().getMethod();
    String path = exchange.getRequest().getPath().value();
    if (path.equals("/version") || path.equals("/health") || path.startsWith("/health/")) {
      return "management";
    }
    return HttpMethod.GET.equals(method) || HttpMethod.HEAD.equals(method)
        ? "web_asset"
        : "unmatched";
  }
}
