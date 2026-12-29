package ec.gob.sumak.registry.adapter.in;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.contracts.registry.v1.RegistryImportGrpc;
import ec.gob.sumak.contracts.registry.v1.RequestRegistryImportRequest;
import io.grpc.BindableService;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerInterceptors;
import io.grpc.Status.Code;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The import ingress has its own credential and refuses every call without it. */
class RegistryImportCredentialInterceptorTest {
  private static final String TOKEN = "synthetic-import-token";

  private static final class Echo extends RegistryImportGrpc.RegistryImportImplBase {
    @Override
    public void requestRegistryImport(
        RequestRegistryImportRequest request,
        StreamObserver<ec.gob.sumak.contracts.registry.v1.RequestRegistryImportResponse> out) {
      out.onNext(
          ec.gob.sumak.contracts.registry.v1.RequestRegistryImportResponse.newBuilder()
              .setStatus("RECEIVED")
              .build());
      out.onCompleted();
    }
  }

  private static Code call(String configured, String presented) throws Exception {
    var name = "import-" + UUID.randomUUID();
    var service = (BindableService) new Echo();
    Server server =
        InProcessServerBuilder.forName(name)
            .directExecutor()
            .addService(
                ServerInterceptors.intercept(
                    service, new RegistryImportCredentialInterceptor(configured)))
            .build()
            .start();
    ManagedChannel channel = InProcessChannelBuilder.forName(name).directExecutor().build();
    try {
      var headers = new Metadata();
      if (presented != null) {
        headers.put(
            Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER),
            "Bearer " + presented);
      }
      var stub =
          RegistryImportGrpc.newBlockingStub(channel)
              .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
      try {
        stub.requestRegistryImport(RequestRegistryImportRequest.getDefaultInstance());
        return Code.OK;
      } catch (StatusRuntimeException failure) {
        return failure.getStatus().getCode();
      }
    } finally {
      channel.shutdownNow();
      server.shutdownNow();
    }
  }

  @Test
  void correctTokenPasses() throws Exception {
    assertThat(call(TOKEN, TOKEN)).isEqualTo(Code.OK);
  }

  @Test
  void missingOrWrongTokenIsUnauthenticated() throws Exception {
    assertThat(call(TOKEN, null)).isEqualTo(Code.UNAUTHENTICATED);
    assertThat(call(TOKEN, "wrong")).isEqualTo(Code.UNAUTHENTICATED);
  }

  @Test
  void unsetTokenRefusesEveryCallFailClosed() throws Exception {
    assertThat(call("", "anything")).isEqualTo(Code.UNAUTHENTICATED);
    assertThat(call(null, "")).isEqualTo(Code.UNAUTHENTICATED);
    assertThat(call("  ", "  ")).isEqualTo(Code.UNAUTHENTICATED);
  }

  @Test
  void theEligibilityCredentialCannotCallImport() throws Exception {
    // Same code path, two tokens: the eligibility token is simply a different secret.
    assertThat(call("import-secret", "eligibility-secret")).isEqualTo(Code.UNAUTHENTICATED);
  }
}
