package ec.gob.sumak.support;

import static org.assertj.core.api.Assertions.assertThat;

import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.ServerCall;
import io.grpc.Status;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class BearerTokenInterceptorTest {
  private record Seen(String token, String correlation, java.util.Map<String, String> trace) {}

  private static final class NoopCall extends ServerCall<String, String> {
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
      // Not used by the interceptor.
    }

    @Override
    public boolean isCancelled() {
      return false;
    }

    @Override
    public MethodDescriptor<String, String> getMethodDescriptor() {
      return null;
    }
  }

  private static Seen run(Metadata headers) {
    var seen = new AtomicReference<Seen>();
    new BearerTokenInterceptor()
        .interceptCall(
            new NoopCall(),
            headers,
            (call, md) -> {
              seen.set(
                  new Seen(
                      BearerTokenInterceptor.ACCESS_TOKEN.get(),
                      BearerTokenInterceptor.INBOUND_CORRELATION_ID.get(),
                      BearerTokenInterceptor.TRACE_HEADERS.get()));
              return new ServerCall.Listener<>() {};
            });
    return seen.get();
  }

  @Test
  void carriesTokenCorrelationAndTraceHeaders() {
    var headers = new Metadata();
    headers.put(BearerTokenInterceptor.AUTHORIZATION, "bEaReR synthetic-token");
    headers.put(BearerTokenInterceptor.CORRELATION, "corr-1");
    headers.put(
        Metadata.Key.of("traceparent", Metadata.ASCII_STRING_MARSHALLER), "00-synthetic-01");

    var seen = run(headers);

    assertThat(seen.token()).isEqualTo("synthetic-token");
    assertThat(seen.correlation()).isEqualTo("corr-1");
    assertThat(seen.trace()).containsOnlyKeys("traceparent");
  }

  @Test
  void ignoresANonBearerScheme() {
    var headers = new Metadata();
    headers.put(BearerTokenInterceptor.AUTHORIZATION, "Basic abc");

    var seen = run(headers);

    assertThat(seen.token()).isNull();
    assertThat(seen.trace()).isEmpty();
  }
}
