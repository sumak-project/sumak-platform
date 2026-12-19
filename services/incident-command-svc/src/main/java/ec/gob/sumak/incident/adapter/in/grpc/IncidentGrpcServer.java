package ec.gob.sumak.incident.adapter.in.grpc;

import ec.gob.sumak.support.ManagedGrpcServer;
import io.grpc.ServerBuilder;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** gRPC listener of the incident API. */
final class IncidentGrpcServer extends ManagedGrpcServer {
  private static final int MAX_INBOUND_MESSAGE_BYTES = 32 * 1024;
  private static final Logger LOG = LoggerFactory.getLogger(IncidentGrpcServer.class);

  IncidentGrpcServer(
      ServerBuilder<?> builder,
      IncidentGrpcService service,
      ServiceCredentialInterceptor credential,
      Duration shutdownGrace) {
    super(
        builder, service, credential, new Settings(LOG, MAX_INBOUND_MESSAGE_BYTES, shutdownGrace));
  }
}
