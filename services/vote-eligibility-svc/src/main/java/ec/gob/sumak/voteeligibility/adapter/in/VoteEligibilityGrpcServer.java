package ec.gob.sumak.voteeligibility.adapter.in;

import ec.gob.sumak.support.ManagedGrpcServer;
import io.grpc.ServerBuilder;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Owns the gRPC server and its health service. The listener is plaintext: transport security
 * belongs to the platform and is not configured here.
 */
final class VoteEligibilityGrpcServer extends ManagedGrpcServer {
  private static final int MAX_INBOUND_MESSAGE_BYTES = 64 * 1024;
  private static final Logger LOG = LoggerFactory.getLogger(VoteEligibilityGrpcServer.class);

  VoteEligibilityGrpcServer(
      ServerBuilder<?> builder,
      VoteProcessAdminGrpcService service,
      VoteEligibilityCredentialInterceptor credential,
      Duration shutdownGrace) {
    super(
        builder, service, credential, new Settings(LOG, MAX_INBOUND_MESSAGE_BYTES, shutdownGrace));
  }
}
