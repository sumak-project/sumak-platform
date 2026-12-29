package ec.gob.sumak.ballot.adapter.in;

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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Authenticates the caller (vote-eligibility-svc) with the service credential, in constant time.
 * With no credential configured every call is refused (fail closed). It only reads the correlation
 * id; no other inbound header is propagated or read, and the token is never logged.
 */
final class BallotCredentialInterceptor implements ServerInterceptor {
  static final Context.Key<String> INBOUND_CORRELATION_ID = Context.key("correlation-id");
  private static final Metadata.Key<String> AUTHORIZATION =
      Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
  private static final Metadata.Key<String> CORRELATION =
      Metadata.Key.of(CorrelationId.HEADER, Metadata.ASCII_STRING_MARSHALLER);
  private static final String SCHEME = "Bearer ";
  private static final Logger LOG = LoggerFactory.getLogger(BallotCredentialInterceptor.class);

  private final byte[] expected;

  BallotCredentialInterceptor(String serviceToken) {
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
    var context = Context.current().withValue(INBOUND_CORRELATION_ID, headers.get(CORRELATION));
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
