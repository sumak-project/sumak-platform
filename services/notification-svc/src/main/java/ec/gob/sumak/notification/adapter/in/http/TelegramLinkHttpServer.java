package ec.gob.sumak.notification.adapter.in.http;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Small JDK listener for {@link TelegramLinkEndpoint}, on its own internal port so it is never
 * mixed with the health surface. It is created only when the inbound secrets are configured.
 */
public final class TelegramLinkHttpServer implements SmartLifecycle {
  private static final Logger LOG = LoggerFactory.getLogger(TelegramLinkHttpServer.class);

  private final TelegramLinkEndpoint endpoint;
  private final int port;
  private HttpServer server;
  private ExecutorService workers;

  public TelegramLinkHttpServer(TelegramLinkEndpoint endpoint, int port) {
    this.endpoint = endpoint;
    this.port = port;
  }

  @Override
  public synchronized void start() {
    if (server != null) {
      return;
    }
    try {
      server = HttpServer.create(new InetSocketAddress(port), 16);
    } catch (IOException failure) {
      LOG.atError()
          .addKeyValue("operation", "telegram_link_http_start")
          .addKeyValue("error_code", "HTTP_START_FAILED")
          .log("Telegram link listener cannot start: {}", failure.getClass().getSimpleName());
      throw new UncheckedIOException("Telegram link listener cannot start", failure);
    }
    workers =
        Executors.newFixedThreadPool(
            4, Thread.ofPlatform().name("telegram-link-http").daemon().factory());
    server.setExecutor(workers);
    server.createContext("/", this::serve);
    server.start();
    LOG.atInfo()
        .addKeyValue("operation", "telegram_link_http_start")
        .log("Telegram link listener started on port {}", server.getAddress().getPort());
  }

  /** The bound port, useful when started on port 0. */
  public synchronized int port() {
    return server == null ? port : server.getAddress().getPort();
  }

  private void serve(HttpExchange exchange) throws IOException {
    try (exchange) {
      var headers = new HashMap<String, String>();
      exchange
          .getRequestHeaders()
          .forEach(
              (name, values) -> {
                if (!values.isEmpty()) {
                  headers.put(name.toLowerCase(java.util.Locale.ROOT), values.get(0));
                }
              });
      // Reads one byte more than the limit so an oversized body is rejected, never truncated.
      byte[] body;
      try (var input = exchange.getRequestBody()) {
        body = input.readNBytes(TelegramLinkEndpoint.MAX_BODY_BYTES + 1);
      }
      var reply =
          endpoint.handle(
              exchange.getRequestMethod(), exchange.getRequestURI().getPath(), headers, body);
      byte[] payload = reply.body().getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().set("Content-Type", "application/json");
      exchange.getResponseHeaders().set("Cache-Control", "no-store");
      exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
      exchange.sendResponseHeaders(reply.status(), payload.length);
      exchange.getResponseBody().write(payload);
    }
  }

  @Override
  public synchronized void stop() {
    if (server == null) {
      return;
    }
    server.stop(1);
    workers.shutdownNow();
    server = null;
    LOG.atInfo()
        .addKeyValue("operation", "telegram_link_http_stop")
        .log("Telegram link listener stopped");
  }

  @Override
  public synchronized boolean isRunning() {
    return server != null;
  }
}
