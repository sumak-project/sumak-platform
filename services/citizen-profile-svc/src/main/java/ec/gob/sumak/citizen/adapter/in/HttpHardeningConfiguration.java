package ec.gob.sumak.citizen.adapter.in;

import ec.gob.sumak.logging.web.CorrelationWebFilter;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.handler.codec.http.HttpResponse;
import org.springframework.boot.reactor.netty.NettyReactiveWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import reactor.netty.http.server.HttpServer;

/** The only HTTP surface is technical health; responses are never cached. */
@Configuration(proxyBeanMethods = false)
class HttpHardeningConfiguration {

  @Bean
  CorrelationWebFilter correlationWebFilter() {
    return new CorrelationWebFilter();
  }

  @Bean
  WebServerFactoryCustomizer<NettyReactiveWebServerFactory> noStoreResponses() {
    return factory -> factory.addServerCustomizers(HttpHardeningConfiguration::addNoStoreHandler);
  }

  private static HttpServer addNoStoreHandler(HttpServer server) {
    return server.doOnConnection(
        connection ->
            connection.addHandlerLast(
                "noStoreResponses",
                new ChannelOutboundHandlerAdapter() {
                  @Override
                  public void write(
                      ChannelHandlerContext context, Object message, ChannelPromise promise)
                      throws Exception {
                    if (message instanceof HttpResponse response) {
                      response.headers().set("Cache-Control", "no-store");
                      response.headers().set("X-Content-Type-Options", "nosniff");
                      response.headers().set("Cross-Origin-Resource-Policy", "same-origin");
                    }
                    super.write(context, message, promise);
                  }
                }));
  }
}
