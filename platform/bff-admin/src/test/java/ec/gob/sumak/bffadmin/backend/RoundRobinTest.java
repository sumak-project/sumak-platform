package ec.gob.sumak.bffadmin.backend;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.bffadmin.support.FakeIdentityServer;
import ec.gob.sumak.contracts.auth.v1.IdentityServiceGrpc;
import ec.gob.sumak.contracts.auth.v1.MyAdminIdentityRequest;
import ec.gob.sumak.contracts.auth.v1.MyAdminIdentityResponse;
import io.grpc.EquivalentAddressGroup;
import io.grpc.NameResolver;
import io.grpc.NameResolverProvider;
import io.grpc.NameResolverRegistry;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** SCRUM-81: calls are spread over every address the target resolves to, as with headless DNS. */
class RoundRobinTest {
  private static final String SCHEME = "synthetic";

  @Test
  void callsReachEveryResolvedAddress() {
    try (var first = new FakeIdentityServer();
        var second = new FakeIdentityServer()) {
      var servers = List.of(first, second);
      servers.forEach(server -> server.respond(MyAdminIdentityResponse.getDefaultInstance()));
      var provider =
          provider(
              servers.stream()
                  .map(server -> new EquivalentAddressGroup(server.address()))
                  .toList());
      NameResolverRegistry.getDefaultRegistry().register(provider);
      var deadline = Duration.ofSeconds(5);
      try (var client = new GrpcClient("synthetic", SCHEME + ":///backend", deadline, deadline)) {
        // The second connection may become ready after the first calls.
        for (int attempt = 0;
            attempt < 500 && servers.stream().anyMatch(server -> server.calls().isEmpty());
            attempt++) {
          var caller = CallContext.accepted("synthetic", "synthetic", GrpcClient.requestDeadline());
          client
              .query(
                  "SYNTHETIC",
                  caller,
                  IdentityServiceGrpc::newFutureStub,
                  stub -> stub.myAdminIdentity(MyAdminIdentityRequest.getDefaultInstance()))
              .block(deadline);
        }
      } finally {
        NameResolverRegistry.getDefaultRegistry().deregister(provider);
      }

      assertThat(servers).allSatisfy(server -> assertThat(server.calls()).isNotEmpty());
    }
  }

  private static NameResolverProvider provider(List<EquivalentAddressGroup> addresses) {
    return new NameResolverProvider() {
      @Override
      public NameResolver newNameResolver(URI target, NameResolver.Args args) {
        if (!SCHEME.equals(target.getScheme())) {
          return null;
        }
        return new NameResolver() {
          @Override
          public String getServiceAuthority() {
            return "localhost";
          }

          @Override
          public void start(Listener2 listener) {
            listener.onResult2(ResolutionResult.newBuilder().setAddresses(addresses).build());
          }

          @Override
          public void shutdown() {}
        };
      }

      @Override
      public String getDefaultScheme() {
        return SCHEME;
      }

      @Override
      protected boolean isAvailable() {
        return true;
      }

      @Override
      protected int priority() {
        return 0;
      }
    };
  }
}
