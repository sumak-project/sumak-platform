package ec.gob.sumak.gateway.notification;

import ec.gob.sumak.gateway.logging.GatewayLogs;
import ec.gob.sumak.gateway.routing.PublicRoutes;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Reports a login when the token operation was answered with {@code 200}, which includes a token
 * refresh. Only the status is read.
 */
final class LoginNotificationFilter implements GlobalFilter, Ordered {
  private final PublicRoutes routes;
  private final LoginNotifier notifier;

  LoginNotificationFilter(PublicRoutes routes, LoginNotifier notifier) {
    this.routes = routes;
    this.notifier = notifier;
  }

  @Override
  public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
    if (!routes.isToken(exchange)) {
      return chain.filter(exchange);
    }
    return chain
        .filter(exchange)
        .then(
            Mono.fromRunnable(
                () -> {
                  if (HttpStatus.OK.equals(exchange.getResponse().getStatusCode())) {
                    notifier.loginSucceeded(GatewayLogs.correlationId(exchange));
                  }
                }));
  }

  @Override
  public int getOrder() {
    return 0;
  }
}
