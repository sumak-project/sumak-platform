package ec.gob.sumak.registry.adapter.in;

import ec.gob.sumak.support.ManagedGrpcServer;
import io.grpc.ServerBuilder;
import io.grpc.ServerInterceptors;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Owns the gRPC server and its health service. The listener is plaintext: transport security
 * belongs to the platform and is not configured here.
 */
final class RegistryGrpcServer extends ManagedGrpcServer {
  private static final int MAX_INBOUND_MESSAGE_BYTES = 16 * 1024;
  private static final Logger LOG = LoggerFactory.getLogger(RegistryGrpcServer.class);

  RegistryGrpcServer(
      ServerBuilder<?> builder,
      RegistryEligibilityGrpcService service,
      RegistryCredentialInterceptor credential,
      RegistryImportGrpcService importService,
      RegistryImportCredentialInterceptor importCredential,
      Duration shutdownGrace) {
    super(
        builder, service, credential, new Settings(LOG, MAX_INBOUND_MESSAGE_BYTES, shutdownGrace));
    // The import ingress has its own credential: eligibility callers cannot reach it.
    builder.addService(ServerInterceptors.intercept(importService, importCredential));
  }
}
