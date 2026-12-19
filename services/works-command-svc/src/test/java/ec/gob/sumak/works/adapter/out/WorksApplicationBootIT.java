package ec.gob.sumak.works.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.contracts.works.v1.WorksRequest;
import ec.gob.sumak.contracts.works.v1.WorksServiceGrpc;
import ec.gob.sumak.works.WorksServiceApplication;
import ec.gob.sumak.works.adapter.in.WorksGrpcServer;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.testcontainers.containers.PostgreSQLContainer;

/** Boots the real service: wiring, runtime role and a listener that refuses anonymous calls. */
class WorksApplicationBootIT {

  @Test
  void bootsAndRefusesAnonymousCalls() throws Exception {
    try (var postgres = new PostgreSQLContainer<>("postgres:16.16-alpine")) {
      postgres.start();
      WorksDatabase.prepare(postgres);
      try (var context =
          SpringApplication.run(
              WorksServiceApplication.class,
              "--server.port=0",
              "--sumak.works.grpc.port=0",
              "--WORKS_DB_URL=" + WorksDatabase.url(postgres),
              "--WORKS_DB_USERNAME=" + WorksDatabase.RUNTIME_USER,
              "--WORKS_DB_PASSWORD=" + WorksDatabase.RUNTIME_PASSWORD)) {
        var channel =
            NettyChannelBuilder.forAddress(
                    "127.0.0.1", context.getBean(WorksGrpcServer.class).port())
                .usePlaintext()
                .build();
        try {
          var stub = WorksServiceGrpc.newBlockingStub(channel);
          assertThatThrownBy(() -> stub.works(WorksRequest.getDefaultInstance()))
              .isInstanceOfSatisfying(
                  StatusRuntimeException.class,
                  failure ->
                      assertThat(failure.getStatus().getCode())
                          .isEqualTo(Status.Code.UNAUTHENTICATED));
        } finally {
          channel.shutdownNow();
        }
      }
    }
  }
}
