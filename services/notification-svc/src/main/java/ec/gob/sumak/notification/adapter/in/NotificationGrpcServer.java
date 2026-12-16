package ec.gob.sumak.notification.adapter.in;

import ec.gob.sumak.support.ManagedGrpcServer;
import io.grpc.ServerBuilder;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Owns the gRPC server and its health service. The listener is plaintext: transport security
 * belongs to the platform and is not configured here.
 */
public final class NotificationGrpcServer extends ManagedGrpcServer {
  private static final int MAX_INBOUND_MESSAGE_BYTES = 16 * 1024;
  private static final Logger LOG = LoggerFactory.getLogger(NotificationGrpcServer.class);

  NotificationGrpcServer(
      ServerBuilder<?> builder,
      NotificationGrpcService service,
      ServiceCredentialInterceptor credential,
      Duration shutdownGrace) {
    super(
        builder, service, credential, new Settings(LOG, MAX_INBOUND_MESSAGE_BYTES, shutdownGrace));
  }
}
