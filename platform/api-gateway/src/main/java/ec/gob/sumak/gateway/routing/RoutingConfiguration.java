package ec.gob.sumak.gateway.routing;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class RoutingConfiguration {

  @Bean
  PublicRoutes publicRoutes(
      @Value("${sumak.gateway.bff-admin.uri:}") String bffAdminUri,
      @Value("${sumak.gateway.keycloak.uri:}") String keycloakUri,
      @Value("${sumak.gateway.keycloak.realm:}") String realm,
      @Value("${SUMAK_ENV:}") String environment) {
    return new PublicRoutes(bffAdminUri, keycloakUri, realm, environment);
  }

  @Bean
  RouteLocator gatewayRoutes(RouteLocatorBuilder builder, PublicRoutes publicRoutes) {
    var routes = builder.routes();
    if (publicRoutes.bffAdmin() != null) {
      routes.route(
          "bff-admin-graphql",
          route -> route.predicate(publicRoutes::isGraphql).uri(publicRoutes.bffAdmin()));
    }
    if (publicRoutes.qaBrowserEnabled()) {
      routes.route(
          "keycloak-browser",
          route -> route.predicate(publicRoutes::isBrowserOidc).uri(publicRoutes.keycloak()));
    }
    if (publicRoutes.keycloak() != null) {
      routes.route(
          "keycloak-token",
          route -> route.predicate(publicRoutes::isToken).uri(publicRoutes.keycloak()));
    }
    return routes.build();
  }
}
