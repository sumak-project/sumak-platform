package ec.gob.sumak.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.grpc.ServerBuilder;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.ServerServiceDefinition;
import io.grpc.inprocess.InProcessServerBuilder;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class ManagedGrpcServerTest {
  private static final ServerInterceptor PASS_THROUGH =
      new ServerInterceptor() {
        @Override
        public <Q, R> ServerCall.Listener<Q> interceptCall(
            ServerCall<Q, R> call, io.grpc.Metadata headers, ServerCallHandler<Q, R> next) {
          return next.startCall(call, headers);
        }
      };

  private static ManagedGrpcServer server(ServerBuilder<?> builder) {
    return new ManagedGrpcServer(
        builder,
        () -> ServerServiceDefinition.builder("synthetic.Service").build(),
        PASS_THROUGH,
        new ManagedGrpcServer.Settings(
            LoggerFactory.getLogger(ManagedGrpcServerTest.class), 1024, Duration.ofSeconds(1)));
  }

  @Test
  void startsOnceStopsAndRestartsAreIdempotent() {
    var server = server(ServerBuilder.forPort(0));
    assertThatThrownBy(server::port).isInstanceOf(IllegalStateException.class);

    server.start();
    server.start();
    assertThat(server.isRunning()).isTrue();
    assertThat(server.port()).isPositive();

    server.stop();
    server.stop();
    assertThat(server.isRunning()).isFalse();
  }

  @Test
  void anOccupiedPortFailsTheStart() throws IOException {
    try (var occupied = new ServerSocket(0)) {
      var server = server(ServerBuilder.forPort(occupied.getLocalPort()));

      assertThatThrownBy(server::start).isInstanceOf(UncheckedIOException.class);
      assertThat(server.isRunning()).isFalse();
    }
  }

  @Test
  void worksWithAnInProcessTransport() {
    var server = server(InProcessServerBuilder.forName("managed-grpc-test"));

    server.start();

    assertThat(server.isRunning()).isTrue();
    server.stop();
  }
}
