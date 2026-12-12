package ec.gob.sumak.notification.adapter.in;

import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.ServerInterceptors;
import io.grpc.health.v1.HealthCheckResponse.ServingStatus;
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
public final class NotificationGrpcServer implements SmartLifecycle {
  private static final int MAX_INBOUND_MESSAGE_BYTES = 16 * 1024;
  private static final Logger LOG = LoggerFactory.getLogger(NotificationGrpcServer.class);

  private final ServerBuilder<?> builder;
  private final NotificationGrpcService service;
  private final Duration shutdownGrace;
  private final HealthStatusManager health = new HealthStatusManager();
  private Server server;

  NotificationGrpcServer(
      ServerBuilder<?> builder,
      NotificationGrpcService service,
      ServiceCredentialInterceptor credential,
      Duration shutdownGrace) {
    this.builder = builder;
    this.service = service;
    this.shutdownGrace = shutdownGrace;
    // The health service stays outside the credential check: probes carry no credential.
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
    setHealth(ServingStatus.SERVING);
    LOG.atInfo()
        .addKeyValue("operation", "grpc_server_start")
        .log("gRPC server started on port {}", server.getPort());
  }

  @Override
  public synchronized void stop() {
    if (server == null) {
      return;
    }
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
    LOG.atInfo().addKeyValue("operation", "grpc_server_stop").log("gRPC server stopped");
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
