package ec.gob.sumak.identity.infrastructure.grpc;

import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.ServerInterceptors;
import io.grpc.health.v1.HealthCheckResponse.ServingStatus;
import io.grpc.protobuf.services.HealthStatusManager;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.springframework.context.SmartLifecycle;

/**
 * Owns the gRPC server and its health service. The listener is plaintext: transport security
 * belongs to the platform and is not configured here.
 */
public final class IdentityGrpcServer implements SmartLifecycle {
  private static final int MAX_INBOUND_MESSAGE_BYTES = 64 * 1024;

  private final ServerBuilder<?> builder;
  private final IdentityGrpcService service;
  private final Duration shutdownGrace;
  private final HealthStatusManager health = new HealthStatusManager();
  private Server server;

  public IdentityGrpcServer(
      ServerBuilder<?> builder, IdentityGrpcService service, Duration shutdownGrace) {
    this.builder = builder;
    this.service = service;
    this.shutdownGrace = shutdownGrace;
    builder
        .addService(ServerInterceptors.intercept(service, new BearerTokenInterceptor()))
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
      throw new UncheckedIOException("gRPC server cannot start", failure);
    }
    setHealth(ServingStatus.SERVING);
  }

  @Override
  public synchronized void stop() {
    if (server == null) {
      return;
    }
    // Not the terminal state: the lifecycle may start this server again.
    setHealth(ServingStatus.NOT_SERVING);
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
  }

  private void setHealth(ServingStatus status) {
    health.setStatus(HealthStatusManager.SERVICE_NAME_ALL_SERVICES, status);
    health.setStatus(service.bindService().getServiceDescriptor().getName(), status);
  }

  @Override
  public synchronized boolean isRunning() {
    return server != null;
  }

  /** The bound port, which differs from the configured one when that is 0. */
  public synchronized int port() {
    if (server == null) {
      throw new IllegalStateException("gRPC server is not running");
    }
    return server.getPort();
  }
}
