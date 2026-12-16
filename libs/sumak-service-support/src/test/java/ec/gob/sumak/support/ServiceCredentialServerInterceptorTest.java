package ec.gob.sumak.support;

import static org.assertj.core.api.Assertions.assertThat;

import io.grpc.Context;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.Status;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class ServiceCredentialServerInterceptorTest {
  private static final Context.Key<String> CORRELATION_ID = Context.key("test.correlation-id");
  private static final Context.Key<Map<String, String>> TRACE = Context.key("test.trace");

  private static final class RecordingCall extends ServerCall<String, String> {
    private Status closed;

    @Override
    public void request(int numMessages) {
      // Not used by the interceptor.
    }

    @Override
    public void sendHeaders(Metadata headers) {
      // Not used by the interceptor.
    }

    @Override
    public void sendMessage(String message) {
      // Not used by the interceptor.
    }

    @Override
    public void close(Status status, Metadata trailers) {
      closed = status;
    }

    @Override
    public boolean isCancelled() {
      return false;
    }

    @Override
    public io.grpc.MethodDescriptor<String, String> getMethodDescriptor() {
      return null;
    }
  }

  private final RecordingCall call = new RecordingCall();
  private String seenCorrelationId;
  private Map<String, String> seenTrace;

  private void intercept(String token, Metadata headers) {
    ServerCallHandler<String, String> next =
        (served, metadata) -> {
          seenCorrelationId = CORRELATION_ID.get();
          seenTrace = TRACE.get();
          return new ServerCall.Listener<>() {};
        };
    new ServiceCredentialServerInterceptor(
        LoggerFactory.getLogger(ServiceCredentialServerInterceptorTest.class),
        new ServiceCredentialServerInterceptor.Keys(CORRELATION_ID, TRACE),
        token) {}.interceptCall(call, headers, next);
  }

  private static Metadata headers(String authorization) {
    var headers = new Metadata();
    if (authorization != null) {
      headers.put(ServiceCredentialServerInterceptor.AUTHORIZATION, authorization);
    }
    return headers;
  }

  @Test
  void carriesCorrelationAndTraceOfAnAuthenticatedCall() {
    var headers = headers("bearer synthetic");
    headers.put(ServiceCredentialServerInterceptor.CORRELATION, "corr-test-12345678");
    headers.put(Metadata.Key.of("traceparent", Metadata.ASCII_STRING_MARSHALLER), "parent");
    headers.put(Metadata.Key.of("tracestate", Metadata.ASCII_STRING_MARSHALLER), "state");

    intercept("synthetic", headers);

    assertThat(call.closed).isNull();
    assertThat(seenCorrelationId).isEqualTo("corr-test-12345678");
    assertThat(seenTrace)
        .containsEntry("traceparent", "parent")
        .containsEntry("tracestate", "state");
  }

  @Test
  void refusesAMissingWrongOrUnconfiguredCredential() {
    for (String[] attempt :
        new String[][] {
          {"synthetic", null},
          {"synthetic", "Basic synthetic"},
          {"synthetic", "Bearer other"},
          {"", "Bearer synthetic"},
          {null, "Bearer synthetic"}
        }) {
      call.closed = null;

      intercept(attempt[0], headers(attempt[1]));

      assertThat(call.closed.getCode()).isEqualTo(Status.Code.UNAUTHENTICATED);
    }
  }
}
