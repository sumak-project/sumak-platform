package ec.gob.sumak.identity.infrastructure.grpc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.infrastructure.telemetry.OtlpCapture;
import ec.gob.sumak.observability.SumakObservability;
import io.grpc.CallOptions;
import io.grpc.ClientInterceptors;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptors;
import io.grpc.ServerServiceDefinition;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.ClientCalls;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.ServerCalls;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

/** Inbound gRPC span: exported over OTLP, continues traceparent, feeds MDC, leaks nothing. */
class GrpcTracingTest {
  private static final String PARENT_TRACE = "0af7651916cd43dd8448eb211c80319c";
  private static final String SECRET = "synthetic-secret-token-value";

  private static final MethodDescriptor.Marshaller<String> TEXT =
      new MethodDescriptor.Marshaller<>() {
        @Override
        public InputStream stream(String value) {
          return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8));
        }

        @Override
        public String parse(InputStream stream) {
          try {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
          } catch (IOException failure) {
            throw new IllegalStateException(failure);
          }
        }
      };

  private static final MethodDescriptor<String, String> ECHO =
      MethodDescriptor.<String, String>newBuilder()
          .setType(MethodDescriptor.MethodType.UNARY)
          .setFullMethodName("sumak.identity.v1.IdentityService/Echo")
          .setRequestMarshaller(TEXT)
          .setResponseMarshaller(TEXT)
          .build();

  @Test
  void inboundCallCreatesAnExportedSpanContinuingTraceparentWithMdcAndNoSensitiveData()
      throws Exception {
    var seenTrace = new AtomicReference<String>();
    var seenSpan = new AtomicReference<String>();
    var seenCorrelation = new AtomicReference<String>();
    try (var otlp = new OtlpCapture()) {
      ServerCallHandler<String, String> handler =
          ServerCalls.asyncUnaryCall(
              (request, observer) -> {
                seenTrace.set(MDC.get("trace_id"));
                seenSpan.set(MDC.get("span_id"));
                seenCorrelation.set(MDC.get("correlation_id"));
                observer.onNext("synthetic-pong");
                observer.onCompleted();
              });
      call(otlp.observability, handler, true);

      assertThat(seenTrace.get()).isEqualTo(PARENT_TRACE);
      assertThat(seenSpan.get()).matches("[0-9a-f]{16}");
      assertThat(seenCorrelation.get()).isEqualTo("11111111-2222-4333-8444-555555555555");
      assertThat(MDC.get("trace_id")).isNull();
      assertThat(otlp.exported())
          .contains(
              "sumak.identity.v1.IdentityService/Echo",
              "rpc.system",
              "rpc.grpc.status_code",
              "correlation_id",
              "identity-svc")
          .doesNotContain(SECRET, "authorization", "Bearer", "synthetic-ping", "synthetic-pong");
    }
  }

  @Test
  void failedCallMarksTheSpanAsErrorWithoutExceptionText() throws Exception {
    try (var otlp = new OtlpCapture()) {
      ServerCallHandler<String, String> handler =
          ServerCalls.asyncUnaryCall(
              (request, observer) ->
                  observer.onError(
                      Status.INTERNAL.withDescription("synthetic-internal-detail").asException()));

      assertThatThrownBy(() -> call(otlp.observability, handler, false))
          .isInstanceOf(StatusRuntimeException.class);

      assertThat(otlp.exported())
          .contains("rpc.grpc.status_code")
          .doesNotContain("synthetic-internal-detail");
    }
  }

  private static void call(
      SumakObservability observability, ServerCallHandler<String, String> handler, boolean headers)
      throws Exception {
    var definition =
        ServerServiceDefinition.builder("sumak.identity.v1.IdentityService")
            .addMethod(ECHO, handler)
            .build();
    var name = InProcessServerBuilder.generateName();
    var server =
        InProcessServerBuilder.forName(name)
            .directExecutor()
            .addService(
                ServerInterceptors.intercept(
                    definition,
                    new TracingInterceptor(observability),
                    new CorrelationIdInterceptor()))
            .build()
            .start();
    var channel = InProcessChannelBuilder.forName(name).directExecutor().build();
    try {
      var metadata = new Metadata();
      if (headers) {
        metadata.put(
            Metadata.Key.of("traceparent", Metadata.ASCII_STRING_MARSHALLER),
            "00-" + PARENT_TRACE + "-b7ad6b7169203331-01");
        metadata.put(
            Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer " + SECRET);
        metadata.put(
            Metadata.Key.of("x-correlation-id", Metadata.ASCII_STRING_MARSHALLER),
            "11111111-2222-4333-8444-555555555555");
      }
      var intercepted =
          ClientInterceptors.intercept(
              channel, MetadataUtils.newAttachHeadersInterceptor(metadata));
      ClientCalls.blockingUnaryCall(intercepted, ECHO, CallOptions.DEFAULT, "synthetic-ping");
    } finally {
      channel.shutdownNow();
      server.shutdownNow();
    }
  }
}
