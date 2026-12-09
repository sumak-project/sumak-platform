package ec.gob.sumak.gateway.support;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Loopback upstream that records what the gateway sends and answers with its own name. */
public final class FakeUpstream implements AutoCloseable {
  public record Received(String method, String uri, Headers headers, byte[] body) {}

  private final HttpServer server;
  private final List<Received> requests = new CopyOnWriteArrayList<>();
  private volatile long delayMillis;

  public FakeUpstream(String name) {
    try {
      server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    } catch (IOException failure) {
      throw new IllegalStateException(failure);
    }
    server.createContext(
        "/",
        exchange -> {
          requests.add(
              new Received(
                  exchange.getRequestMethod(),
                  exchange.getRequestURI().toString(),
                  exchange.getRequestHeaders(),
                  exchange.getRequestBody().readAllBytes()));
          try {
            Thread.sleep(delayMillis);
          } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
          }
          byte[] answer = name.getBytes(StandardCharsets.UTF_8);
          exchange.sendResponseHeaders(200, answer.length);
          try (var out = exchange.getResponseBody()) {
            out.write(answer);
          }
        });
    server.start();
  }

  public String uri() {
    return "http://localhost:" + server.getAddress().getPort();
  }

  public List<Received> requests() {
    return requests;
  }

  public void delay(long millis) {
    delayMillis = millis;
  }

  public void reset() {
    delayMillis = 0;
    requests.clear();
  }

  @Override
  public void close() {
    server.stop(0);
  }
}
