package ec.gob.sumak.gateway.errors;

import ec.gob.sumak.gateway.logging.GatewayLogs;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.stereotype.Component;
import org.springframework.web.ErrorResponse;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebExceptionHandler;
import reactor.core.publisher.Mono;

/**
 * Answers every gateway failure with a status and an empty body: no path, address, exception text
 * or token content leaves the process or reaches the log. Upstream responses pass through
 * unchanged.
 */
@Component
@Order(-2)
class SanitizedErrorHandler implements WebExceptionHandler {
  private static final Logger LOG = LoggerFactory.getLogger(SanitizedErrorHandler.class);

  @Override
  public Mono<Void> handle(ServerWebExchange exchange, Throwable failure) {
    var response = exchange.getResponse();
    if (response.isCommitted()) {
      return Mono.error(failure);
    }
    HttpStatusCode status = status(failure);
    if (status.is5xxServerError()) {
      exchange.getAttributes().put(GatewayLogs.FAILURE_LOGGED_ATTRIBUTE, Boolean.TRUE);
      GatewayLogs.log(
          LOG,
          Level.ERROR,
          exchange,
          "gateway_error",
          errorCode(status),
          null,
          "request failed status={} cause={}",
          status.value(),
          failure.getClass().getSimpleName());
    } else {
      GatewayLogs.log(
          LOG,
          Level.DEBUG,
          exchange,
          "gateway_error",
          null,
          null,
          "request answered status={} cause={}",
          status.value(),
          failure.getClass().getSimpleName());
    }
    // Drop anything copied from an upstream response before the failure.
    response.getHeaders().clear();
    response.setStatusCode(status);
    return response.setComplete();
  }

  private static String errorCode(HttpStatusCode status) {
    return switch (status.value()) {
      case 502 -> "UPSTREAM_UNREACHABLE";
      case 503 -> "KEYSET_UNAVAILABLE";
      case 504 -> "UPSTREAM_TIMEOUT";
      default -> "GATEWAY_INTERNAL_ERROR";
    };
  }

  private static HttpStatusCode status(Throwable failure) {
    if (failure instanceof ErrorResponse known) {
      return known.getStatusCode();
    }
    // The key set used to verify tokens could not be read.
    if (failure instanceof AuthenticationServiceException) {
      return HttpStatus.SERVICE_UNAVAILABLE;
    }
    // Refused, unresolved or broken upstream connection.
    if (failure instanceof IOException) {
      return HttpStatus.BAD_GATEWAY;
    }
    return HttpStatus.INTERNAL_SERVER_ERROR;
  }
}
