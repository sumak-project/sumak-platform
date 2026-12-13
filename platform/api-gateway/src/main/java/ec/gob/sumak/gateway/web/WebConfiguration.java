package ec.gob.sumak.gateway.web;

import ec.gob.sumak.gateway.routing.PublicRoutes;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

  private static final Logger LOG = LoggerFactory.getLogger(WebConfiguration.class);

  /** Applies to the web files only; the gateway answers have no content to protect. */
  private static final String CONTENT_SECURITY_POLICY =
      "default-src 'self'; img-src 'self' data:; object-src 'none'; base-uri 'none';"
          + " form-action 'self'; frame-ancestors 'none'";

  /** The two Google endpoints the Firebase web SDK calls to register a browser for push. */
  private static final String PUSH_CONNECT_SRC =
      "; connect-src 'self' https://firebaseinstallations.googleapis.com"
          + " https://fcmregistrations.googleapis.com";

  @Bean
  WebAssets webAssets(
      @Value("${sumak.gateway.web.root:}") String root,
      @Value("${sumak.gateway.keycloak.realm:}") String realm,
      @Value("${sumak.gateway.web.firebase.api-key:}") String apiKey,
      @Value("${sumak.gateway.web.firebase.auth-domain:}") String authDomain,
      @Value("${sumak.gateway.web.firebase.project-id:}") String projectId,
      @Value("${sumak.gateway.web.firebase.messaging-sender-id:}") String messagingSenderId,
      @Value("${sumak.gateway.web.firebase.app-id:}") String appId,
      @Value("${sumak.gateway.web.firebase.vapid-key:}") String vapidKey,
      PublicRoutes routes) {
    var assets =
        new WebAssets(
            root,
            realm,
            routes.qaBrowserEnabled(),
            Map.of(
                "apiKey", apiKey,
                "authDomain", authDomain,
                "projectId", projectId,
                "messagingSenderId", messagingSenderId,
                "appId", appId,
                "vapidKey", vapidKey));
    LOG.atInfo()
        .addKeyValue("operation", "web_configure")
        .log("web push {}", assets.pushEnabled() ? "enabled" : "disabled");
    return assets;
  }

  @Bean
  RouterFunction<ServerResponse> webRoutes(WebAssets assets) {
    String policy =
        assets.pushEnabled() ? CONTENT_SECURITY_POLICY + PUSH_CONNECT_SRC : CONTENT_SECURITY_POLICY;
    return RouterFunctions.route(
        request -> assets.matches(request.exchange()),
        request -> {
          String path = request.uri().getRawPath();
          var response = ServerResponse.ok().header("Content-Security-Policy", policy);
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
