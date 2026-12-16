package ec.gob.sumak.gateway.config;

import ec.gob.sumak.gateway.routing.CitizenRegistrationFilter;
import ec.gob.sumak.gateway.routing.PublicRoutes;
import ec.gob.sumak.gateway.web.WebAssets;
import java.util.function.Predicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.server.resource.web.server.authentication.ServerBearerTokenAuthenticationConverter;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.ServerAuthenticationEntryPoint;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatcher;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatcher.MatchResult;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@Configuration(proxyBeanMethods = false)
public class GatewaySecurityConfiguration {

  @Bean
  SecurityWebFilterChain gatewaySecurity(
      ServerHttpSecurity http, PublicRoutes routes, WebAssets web) {
    // No detail: the default challenge repeats why a token was rejected.
    ServerAuthenticationEntryPoint unauthorized =
        (exchange, failure) -> {
          var response = exchange.getResponse();
          response.setStatusCode(HttpStatus.UNAUTHORIZED);
          response.getHeaders().set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
          return response.setComplete();
        };
    var bearer = new ServerBearerTokenAuthenticationConverter();
    return http.csrf(ServerHttpSecurity.CsrfSpec::disable)
        .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
        .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
        .logout(ServerHttpSecurity.LogoutSpec::disable)
        .requestCache(cache -> cache.disable())
        .authorizeExchange(
            exchange ->
                exchange
                    .pathMatchers("/health", "/health/**", "/version")
                    .permitAll()
                    .matchers(matching(web::matches))
                    .permitAll()
                    .matchers(matching(routes::isToken))
                    .permitAll()
                    .matchers(matching(routes::isBrowserOidc))
                    .permitAll()
                    .matchers(matching(CitizenRegistrationFilter::allowed))
                    .permitAll()
                    .matchers(matching(routes::isGraphql))
                    .authenticated()
                    .anyExchange()
                    .denyAll())
        .exceptionHandling(errors -> errors.authenticationEntryPoint(unauthorized))
        .oauth2ResourceServer(
            server ->
                server
                    // Tokens are read on GraphQL only; other operations ignore the header.
                    .bearerTokenConverter(
                        exchange ->
                            routes.isGraphql(exchange) ? bearer.convert(exchange) : Mono.empty())
                    .authenticationEntryPoint(unauthorized)
                    .jwt(jwt -> {}))
        .build();
  }

  private static ServerWebExchangeMatcher matching(Predicate<ServerWebExchange> predicate) {
    return exchange -> predicate.test(exchange) ? MatchResult.match() : MatchResult.notMatch();
  }
}
