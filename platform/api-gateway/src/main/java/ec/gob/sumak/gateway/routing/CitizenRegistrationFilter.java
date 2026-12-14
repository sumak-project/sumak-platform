package ec.gob.sumak.gateway.routing;

import java.time.Duration;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

/**
 * Only the fixed document can cross the anonymous boundary. Re-encode to avoid parser ambiguity.
 */
@Component
@Order(-110)
public final class CitizenRegistrationFilter implements WebFilter {
  private static final String KEY = CitizenRegistrationFilter.class.getName();
  private static final String DOCUMENT =
      "mutation RegisterCitizen($input: RegisterCitizenInput!) { registerCitizen(input: $input) }";
  private final JsonMapper json = new JsonMapper();
  private final PublicRoutes routes;
  private final boolean enabled;

  CitizenRegistrationFilter(
      PublicRoutes routes,
      @Value("${SUMAK_ENV:}") String environment,
      @Value("${SUMAK_LOCAL_REGISTRATION:false}") boolean local) {
    this.routes = routes;
    enabled = "qa".equals(environment) || (local && "dev".equals(environment));
  }

  public static boolean allowed(ServerWebExchange exchange) {
    return Boolean.TRUE.equals(exchange.getAttribute(KEY));
  }

  @Override
  public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
    var headers = exchange.getRequest().getHeaders();
    if (!enabled
        || !routes.isGraphql(exchange)
        || headers.containsHeader(HttpHeaders.AUTHORIZATION)
        || headers.containsHeader(HttpHeaders.CONTENT_ENCODING)
        || !MediaType.APPLICATION_JSON.isCompatibleWith(headers.getContentType())) {
      return chain.filter(exchange);
    }
    return DataBufferUtils.join(exchange.getRequest().getBody(), 8192)
        .timeout(Duration.ofSeconds(3))
        .map(RequestSizeLimitFilter::drain)
        .map(
            bytes -> {
              var root = json.readTree(bytes);
              if (root == null
                  || root.size() != 2
                  || !root.path("variables").isObject()
                  || !DOCUMENT.equals(root.path("query").asString(""))) return exchange;
              var request = RequestSizeLimitFilter.buffered(exchange, json.writeValueAsBytes(root));
              var allowed = exchange.mutate().request(request).build();
              allowed.getAttributes().put(KEY, true);
              LoggerFactory.getLogger(getClass()).debug("Anonymous registration document accepted");
              return allowed;
            })
        .onErrorReturn(exchange)
        .defaultIfEmpty(exchange)
        .flatMap(chain::filter);
  }
}
