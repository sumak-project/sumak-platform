package ec.gob.sumak.ballot.adapter.in;

import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.ServerInterceptors;
import io.grpc.protobuf.services.HealthStatusManager;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Owns the gRPC server and its health service. The listener is plaintext: transport security
 * belongs to the platform and is not configured here.
 */
final class BallotGrpcServer implements SmartLifecycle {
  private static final int MAX_INBOUND_MESSAGE_BYTES = 1024 * 1024;
  private static final Logger LOG = LoggerFactory.getLogger(BallotGrpcServer.class);

  private final ServerBuilder<?> builder;
  private final Duration shutdownGrace;
  private final HealthStatusManager health = new HealthStatusManager();
  private final String serviceName;
  private Server server;

  BallotGrpcServer(
      ServerBuilder<?> builder,
      BallotGrpcService service,
      BallotCredentialInterceptor credential,
      Duration shutdownGrace) {
    this.builder = builder;
    this.shutdownGrace = shutdownGrace;
    this.serviceName = service.bindService().getServiceDescriptor().getName();
    builder
        .addService(ServerInterceptors.intercept(service, credential))
        .addService(health.getHealthService())
        .maxInboundMessageSize(MAX_INBOUND_MESSAGE_BYTES);
  }

  @Override
  public synchronized void start() {
    if (server != null) {
      return;
    }
    try {
      server = builder.build().start();
    } catch (IOException failure) {
      LOG.atError()
          .addKeyValue("operation", "grpc_server_start")
          .addKeyValue("error_code", "GRPC_START_FAILED")
          .log("gRPC server cannot start: {}", failure.getClass().getSimpleName());
      throw new UncheckedIOException("gRPC server cannot start", failure);
    }
    setHealth(io.grpc.health.v1.HealthCheckResponse.ServingStatus.SERVING);
    LOG.atInfo()
        .addKeyValue("operation", "grpc_server_start")
        .log("gRPC server started on port {}", server.getPort());
  }

  @Override
  public synchronized void stop() {
    if (server == null) {
      return;
    }
    setHealth(io.grpc.health.v1.HealthCheckResponse.ServingStatus.NOT_SERVING);
    server.shutdown();
    try {
      if (!server.awaitTermination(shutdownGrace.toMillis(), TimeUnit.MILLISECONDS)) {
        server.shutdownNow();
      }
    } catch (InterruptedException interrupted) {
      server.shutdownNow();
      Thread.currentThread().interrupt();
    }
    server = null;
    LOG.atInfo().addKeyValue("operation", "grpc_server_stop").log("gRPC server stopped");
  }

  private void setHealth(io.grpc.health.v1.HealthCheckResponse.ServingStatus status) {
    health.setStatus(HealthStatusManager.SERVICE_NAME_ALL_SERVICES, status);
    health.setStatus(serviceName, status);
  }

  @Override
  public synchronized boolean isRunning() {
    return server != null;
  }
}
