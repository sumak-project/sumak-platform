package ec.gob.sumak.identity.infrastructure.grpc;

import io.grpc.Context;
import io.grpc.Contexts;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;

/**
 * Carries the access token of the {@code authorization} metadata entry to the call context. It only
 * extracts; validation belongs to the authentication use case.
 */
final class BearerTokenInterceptor implements ServerInterceptor {
  static final Metadata.Key<String> AUTHORIZATION =
      Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
  static final Context.Key<String> ACCESS_TOKEN = Context.key("identity.access-token");
  private static final String SCHEME = "Bearer ";

  @Override
  public <Q, R> ServerCall.Listener<Q> interceptCall(
      ServerCall<Q, R> call, Metadata headers, ServerCallHandler<Q, R> next) {
    String header = headers.get(AUTHORIZATION);
    if (header == null || !header.regionMatches(true, 0, SCHEME, 0, SCHEME.length())) {
      return next.startCall(call, headers);
    }
    var context = Context.current().withValue(ACCESS_TOKEN, header.substring(SCHEME.length()));
    return Contexts.interceptCall(context, call, headers, next);
  }
}
