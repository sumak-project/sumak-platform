package ec.gob.sumak.config.adapter.in;

import ec.gob.sumak.logging.CorrelationId;
import io.grpc.Context;
import io.grpc.Contexts;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;

/**
 * Carries the access token of the {@code authorization} metadata entry to the call context. It only
 * extracts; validation belongs to the authorization use case.
 */
final class BearerTokenInterceptor implements ServerInterceptor {
  static final Metadata.Key<String> AUTHORIZATION =
      Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
  static final Metadata.Key<String> CORRELATION =
      Metadata.Key.of(CorrelationId.HEADER, Metadata.ASCII_STRING_MARSHALLER);
  static final Context.Key<String> ACCESS_TOKEN = Context.key("config.access-token");

  /** The inbound {@code x-correlation-id}, unvalidated; {@code CorrelationId.open} checks it. */
  static final Context.Key<String> INBOUND_CORRELATION_ID = Context.key("config.correlation-id");

  private static final String SCHEME = "Bearer ";

  @Override
  public <Q, R> ServerCall.Listener<Q> interceptCall(
      ServerCall<Q, R> call, Metadata headers, ServerCallHandler<Q, R> next) {
    String header = headers.get(AUTHORIZATION);
    var context = Context.current().withValue(INBOUND_CORRELATION_ID, headers.get(CORRELATION));
    if (header != null && header.regionMatches(true, 0, SCHEME, 0, SCHEME.length())) {
      context = context.withValue(ACCESS_TOKEN, header.substring(SCHEME.length()));
    }
    return Contexts.interceptCall(context, call, headers, next);
  }
}
