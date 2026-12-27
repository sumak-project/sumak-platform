package ec.gob.sumak.config.adapter.in;

import ec.gob.sumak.support.BearerTokenInterceptor;
import ec.gob.sumak.support.ManagedGrpcServer;
import io.grpc.ServerBuilder;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Owns the gRPC server and its health service. The listener is plaintext: transport security
 * belongs to the platform and is not configured here.
 */
public final class ConfigGrpcServer extends ManagedGrpcServer {
  private static final int MAX_INBOUND_MESSAGE_BYTES = 64 * 1024;
  private static final Logger LOG = LoggerFactory.getLogger(ConfigGrpcServer.class);

  public ConfigGrpcServer(
      ServerBuilder<?> builder, ConfigGrpcService service, Duration shutdownGrace) {
    super(
        builder,
        service,
        new BearerTokenInterceptor(),
        new Settings(LOG, MAX_INBOUND_MESSAGE_BYTES, shutdownGrace));
  }
}
