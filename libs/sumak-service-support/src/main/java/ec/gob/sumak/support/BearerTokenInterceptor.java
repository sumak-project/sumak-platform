package ec.gob.sumak.support;

import ec.gob.sumak.logging.CorrelationId;
import io.grpc.Context;
import io.grpc.Contexts;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import java.util.HashMap;
import java.util.Map;

/**
 * Carries the access token of the {@code authorization} metadata entry, the inbound correlation id
 * and the W3C trace headers to the call context. It only extracts; validation belongs to the
 * authorization use case of each service.
 */
public final class BearerTokenInterceptor implements ServerInterceptor {
  public static final Metadata.Key<String> AUTHORIZATION =
      Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
  public static final Metadata.Key<String> CORRELATION =
      Metadata.Key.of(CorrelationId.HEADER, Metadata.ASCII_STRING_MARSHALLER);
  public static final Context.Key<String> ACCESS_TOKEN = Context.key("sumak.access-token");

  /** The inbound {@code x-correlation-id}, unvalidated; {@code CorrelationId.open} checks it. */
  public static final Context.Key<String> INBOUND_CORRELATION_ID =
      Context.key("sumak.correlation-id");

  /** W3C trace headers of the inbound call, for the server span parent. */
  public static final Context.Key<Map<String, String>> TRACE_HEADERS =
      Context.key("sumak.trace-headers");

  private static final Metadata.Key<String> TRACEPARENT =
      Metadata.Key.of("traceparent", Metadata.ASCII_STRING_MARSHALLER);
  private static final Metadata.Key<String> TRACESTATE =
      Metadata.Key.of("tracestate", Metadata.ASCII_STRING_MARSHALLER);

  private static final String SCHEME = "Bearer ";

  @Override
  public <Q, R> ServerCall.Listener<Q> interceptCall(
      ServerCall<Q, R> call, Metadata headers, ServerCallHandler<Q, R> next) {
    String header = headers.get(AUTHORIZATION);
    var trace = new HashMap<String, String>();
    var traceparent = headers.get(TRACEPARENT);
    if (traceparent != null) {
      trace.put("traceparent", traceparent);
    }
    var tracestate = headers.get(TRACESTATE);
    if (tracestate != null) {
      trace.put("tracestate", tracestate);
    }
    var context =
        Context.current()
            .withValue(INBOUND_CORRELATION_ID, headers.get(CORRELATION))
            .withValue(TRACE_HEADERS, trace);
    if (header != null && header.regionMatches(true, 0, SCHEME, 0, SCHEME.length())) {
      context = context.withValue(ACCESS_TOKEN, header.substring(SCHEME.length()));
    }
    return Contexts.interceptCall(context, call, headers, next);
  }
}
