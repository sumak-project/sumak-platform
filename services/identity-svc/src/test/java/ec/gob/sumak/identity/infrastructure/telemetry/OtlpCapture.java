package ec.gob.sumak.identity.infrastructure.telemetry;

import com.sun.net.httpserver.HttpServer;
import ec.gob.sumak.observability.ObservabilityConfig;
import ec.gob.sumak.observability.SumakObservability;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A local OTLP/HTTP receiver: a real {@link SumakObservability} exports to it over the wire, so
 * tests prove what leaves the process (span names, attributes) without a Collector. Bodies are kept
 * as ISO-8859-1 text so the protobuf string fields can be searched.
 */
public final class OtlpCapture implements AutoCloseable {
  private final HttpServer http;
  private final List<String> bodies = new CopyOnWriteArrayList<>();
  public final SumakObservability observability;

  public OtlpCapture() throws IOException {
    http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    http.createContext(
        "/v1/traces",
        exchange -> {
          bodies.add(
              new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1));
          exchange.sendResponseHeaders(200, -1);
          exchange.close();
        });
    http.start();
    var env =
        Map.of(
            "OTEL_EXPORTER_OTLP_ENDPOINT", "http://127.0.0.1:" + http.getAddress().getPort(),
            "OTEL_EXPORTER_OTLP_PROTOCOL", "http/protobuf",
            "APP_VERSION", "test");
    observability = SumakObservability.create(ObservabilityConfig.fromEnv(env, "identity-svc"));
  }

  /** Flushes the exporter and returns everything received so far. */
  public String exported() {
    observability.flush();
    return String.join("\n", bodies);
  }

  @Override
  public void close() {
    observability.close();
    http.stop(0);
  }
}
