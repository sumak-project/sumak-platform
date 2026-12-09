package ec.gob.sumak.bffadmin.telemetry;

import io.grpc.Metadata;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.propagation.TextMapGetter;
import io.opentelemetry.context.propagation.TextMapSetter;
import org.springframework.http.HttpHeaders;

/** W3C trace context carriers for the HTTP request in and the gRPC metadata out. */
public final class Tracing {
  private static final TextMapGetter<HttpHeaders> HTTP_GETTER =
      new TextMapGetter<>() {
        @Override
        public Iterable<String> keys(HttpHeaders headers) {
          return headers.headerNames();
        }

        @Override
        public String get(HttpHeaders headers, String key) {
          return headers == null ? null : headers.getFirst(key);
        }
      };

  private static final TextMapSetter<Metadata> GRPC_SETTER =
      (metadata, key, value) -> {
        if (metadata != null) {
          metadata.put(Metadata.Key.of(key, Metadata.ASCII_STRING_MARSHALLER), value);
        }
      };

  private Tracing() {}

  /** Parent of the inbound request: the caller {@code traceparent}, or root when absent/invalid. */
  public static Context extract(OpenTelemetry telemetry, HttpHeaders headers) {
    return telemetry
        .getPropagators()
        .getTextMapPropagator()
        .extract(Context.root(), headers, HTTP_GETTER);
  }

  /** Writes {@code traceparent}/{@code tracestate} of {@code context} into the gRPC headers. */
  public static void inject(OpenTelemetry telemetry, Context context, Metadata headers) {
    telemetry.getPropagators().getTextMapPropagator().inject(context, headers, GRPC_SETTER);
  }
}
