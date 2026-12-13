package ec.gob.sumak.gateway.web;

import ec.gob.sumak.gateway.routing.PublicRoutes;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerResponse;

@Configuration(proxyBeanMethods = false)
class WebConfiguration {

  /** Applies to the web files only; the gateway answers have no content to protect. */
  private static final String CONTENT_SECURITY_POLICY =
      "default-src 'self'; img-src 'self' data:; object-src 'none'; base-uri 'none';"
          + " form-action 'self'; frame-ancestors 'none'";

  @Bean
  WebAssets webAssets(
      @Value("${sumak.gateway.web.root:}") String root,
      @Value("${sumak.gateway.keycloak.realm:}") String realm,
      PublicRoutes routes) {
    return new WebAssets(root, realm, routes.qaBrowserEnabled());
  }

  @Bean
  RouterFunction<ServerResponse> webRoutes(WebAssets assets) {
    return RouterFunctions.route(
        request -> assets.matches(request.exchange()),
        request -> {
          String path = request.uri().getRawPath();
          var response =
              ServerResponse.ok().header("Content-Security-Policy", CONTENT_SECURITY_POLICY);
          return assets
              .file(path)
              .map(
                  file -> {
                    var resource = new FileSystemResource(file);
                    return response
                        .contentType(
                            MediaTypeFactory.getMediaType(resource)
                                .orElse(MediaType.APPLICATION_OCTET_STREAM))
                        .body(BodyInserters.fromResource(resource));
                  })
              .orElseGet(
                  () ->
                      response.contentType(MediaType.APPLICATION_JSON).bodyValue(assets.config()));
        });
  }
}
