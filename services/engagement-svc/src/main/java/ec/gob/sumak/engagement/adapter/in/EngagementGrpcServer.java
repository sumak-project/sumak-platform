package ec.gob.sumak.engagement.adapter.in;

import ec.gob.sumak.support.ManagedGrpcServer;
import io.grpc.ServerBuilder;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Owns the gRPC server and its health service. The listener is plaintext: transport security
 * belongs to the platform and is not configured here.
 */
final class EngagementGrpcServer extends ManagedGrpcServer {
  private static final int MAX_INBOUND_MESSAGE_BYTES = 64 * 1024;
  private static final Logger LOG = LoggerFactory.getLogger(EngagementGrpcServer.class);

  EngagementGrpcServer(
      ServerBuilder<?> builder,
      EngagementGrpcService service,
      EngagementCredentialInterceptor credential,
      Duration shutdownGrace) {
    super(
        builder, service, credential, new Settings(LOG, MAX_INBOUND_MESSAGE_BYTES, shutdownGrace));
  }
}
