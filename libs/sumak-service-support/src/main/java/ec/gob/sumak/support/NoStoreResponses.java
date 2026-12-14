package ec.gob.sumak.support;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.handler.codec.http.HttpResponse;
import reactor.netty.http.server.HttpServer;

/** Adds the no-store and sniffing protection headers to every response of a Netty server. */
public final class NoStoreResponses {
  private NoStoreResponses() {}

  public static HttpServer addTo(HttpServer server) {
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
