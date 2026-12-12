package ec.gob.sumak.notification.adapter.in;

import ec.gob.sumak.logging.CorrelationId;
import io.grpc.Context;
import io.grpc.Contexts;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Authenticates the calling service (the BFF) with a bearer service credential and carries the
 * inbound correlation and W3C trace headers to the call context. Fail closed: with no configured
 * credential every call is refused. mTLS or an identity-svc authority replaces this in a follow-up.
 * The credential is compared in constant time and never logged.
 */
final class ServiceCredentialInterceptor implements ServerInterceptor {
  private static final Logger LOG = LoggerFactory.getLogger(ServiceCredentialInterceptor.class);
  static final Metadata.Key<String> AUTHORIZATION =
      Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
  static final Metadata.Key<String> CORRELATION =
      Metadata.Key.of(CorrelationId.HEADER, Metadata.ASCII_STRING_MARSHALLER);
  static final Context.Key<String> INBOUND_CORRELATION_ID =
      Context.key("notification.correlation-id");
  static final Context.Key<Map<String, String>> TRACE_HEADERS =
      Context.key("notification.trace-headers");

  private static final Metadata.Key<String> TRACEPARENT =
      Metadata.Key.of("traceparent", Metadata.ASCII_STRING_MARSHALLER);
  private static final Metadata.Key<String> TRACESTATE =
      Metadata.Key.of("tracestate", Metadata.ASCII_STRING_MARSHALLER);
  private static final String SCHEME = "Bearer ";

  private final byte[] expected;

  ServiceCredentialInterceptor(String serviceToken) {
    this.expected =
        serviceToken == null || serviceToken.isBlank()
            ? null
            : serviceToken.getBytes(StandardCharsets.UTF_8);
  }

  @Override
  public <Q, R> ServerCall.Listener<Q> interceptCall(
      ServerCall<Q, R> call, Metadata headers, ServerCallHandler<Q, R> next) {
    if (!authenticated(headers.get(AUTHORIZATION))) {
      LOG.atWarn()
          .addKeyValue("operation", "grpc_authenticate")
          .addKeyValue("error_code", "UNAUTHENTICATED")
          .log("gRPC call rejected: missing or invalid service credential");
      call.close(Status.UNAUTHENTICATED.withDescription("UNAUTHENTICATED"), new Metadata());
      return new ServerCall.Listener<>() {};
    }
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
    return Contexts.interceptCall(context, call, headers, next);
  }

  private boolean authenticated(String header) {
    if (expected == null || header == null) {
      return false;
    }
    if (!header.regionMatches(true, 0, SCHEME, 0, SCHEME.length())) {
      return false;
    }
    byte[] presented = header.substring(SCHEME.length()).getBytes(StandardCharsets.UTF_8);
    return MessageDigest.isEqual(presented, expected);
  }
}
