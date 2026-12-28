package ec.gob.sumak.media.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.contracts.media.v1.CreateUploadIntentRequest;
import ec.gob.sumak.contracts.media.v1.MediaServiceGrpc;
import ec.gob.sumak.media.MediaServiceApplication;
import ec.gob.sumak.media.adapter.in.MediaGrpcServer;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.testcontainers.containers.PostgreSQLContainer;

/** Boots the real service: wiring, runtime role and a listener that refuses anonymous calls. */
class MediaApplicationBootIT {

  @Test
  void bootsAndRefusesAnonymousCalls() throws Exception {
    try (var postgres = new PostgreSQLContainer<>("postgres:16.16-alpine")) {
      postgres.start();
      MediaDatabase.prepare(postgres);
      try (var context =
          SpringApplication.run(
              MediaServiceApplication.class,
              "--server.port=0",
              "--sumak.media.grpc.port=0",
              "--MEDIA_DB_URL=" + MediaDatabase.url(postgres),
              "--MEDIA_DB_USERNAME=" + MediaDatabase.RUNTIME_USER,
              "--MEDIA_DB_PASSWORD=" + MediaDatabase.RUNTIME_PASSWORD)) {
        var channel =
            NettyChannelBuilder.forAddress(
                    "127.0.0.1", context.getBean(MediaGrpcServer.class).port())
                .usePlaintext()
                .build();
        try {
          var stub = MediaServiceGrpc.newBlockingStub(channel);
          assertThatThrownBy(
                  () -> stub.createUploadIntent(CreateUploadIntentRequest.getDefaultInstance()))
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
