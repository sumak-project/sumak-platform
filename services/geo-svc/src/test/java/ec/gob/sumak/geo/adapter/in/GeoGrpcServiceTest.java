package ec.gob.sumak.geo.adapter.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.contracts.geo.v1.GeoServiceGrpc;
import ec.gob.sumak.contracts.geo.v1.ListParishesRequest;
import ec.gob.sumak.geo.adapter.TestTelemetry;
import ec.gob.sumak.geo.application.GeoStoreException;
import ec.gob.sumak.geo.application.InMemoryGeo;
import ec.gob.sumak.geo.application.ParishQueryService;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerInterceptors;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.MetadataUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GeoGrpcServiceTest {
  private static final String TOKEN = "synthetic-service-token";

  private final InMemoryGeo geo = new InMemoryGeo();
  private final TestTelemetry otel = new TestTelemetry();
  private Server server;
  private ManagedChannel channel;

  @BeforeEach
  void start() throws Exception {
    String name = InProcessServerBuilder.generateName();
    server =
        InProcessServerBuilder.forName(name)
            .directExecutor()
            .addService(
                ServerInterceptors.intercept(
                    new GeoGrpcService(new ParishQueryService(geo), otel.telemetry),
                    new ServiceCredentialInterceptor(TOKEN)))
            .build()
            .start();
    channel = InProcessChannelBuilder.forName(name).directExecutor().build();
  }

  @AfterEach
  void stop() {
    channel.shutdownNow();
    server.shutdownNow();
    otel.close();
  }

  private GeoServiceGrpc.GeoServiceBlockingStub stub(String token) {
    var headers = new Metadata();
    headers.put(
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer " + token);
    return GeoServiceGrpc.newBlockingStub(channel)
        .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
  }

  @Test
  void listsTheActiveParishes() {
    var response = stub(TOKEN).listParishes(ListParishesRequest.getDefaultInstance());

    assertThat(response.getParishesList())
        .singleElement()
        .satisfies(
            parish -> {
              assertThat(parish.getParishRef()).isEqualTo(geo.parish.ref().toString());
              assertThat(parish.getCode()).isEqualTo("SYN-PARISH-01");
              assertThat(parish.getTerritoryVersion()).isEqualTo(3);
            });
    assertThat(otel.exporter.getFinishedSpanItems()).hasSize(1);
  }

  @Test
  void wrongCredentialIsRejected() {
    var stub = stub("wrong");
    assertThatThrownBy(() -> stub.listParishes(ListParishesRequest.getDefaultInstance()))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            failure ->
                assertThat(failure.getStatus().getCode()).isEqualTo(Status.Code.UNAUTHENTICATED));
  }

  @Test
  void storeFailureLeavesOnlyAFixedCode() {
    geo.failure = new GeoStoreException("secret detail", null);
    var stub = stub(TOKEN);

    assertThatThrownBy(() -> stub.listParishes(ListParishesRequest.getDefaultInstance()))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            failure -> {
              assertThat(failure.getStatus().getCode()).isEqualTo(Status.Code.UNAVAILABLE);
              assertThat(failure.getStatus().getDescription()).isEqualTo("PARISHES_UNAVAILABLE");
            });
  }
}
