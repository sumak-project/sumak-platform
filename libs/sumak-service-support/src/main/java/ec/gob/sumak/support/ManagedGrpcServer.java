package ec.gob.sumak.support;

import io.grpc.BindableService;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.ServerInterceptor;
import io.grpc.ServerInterceptors;
import io.grpc.health.v1.HealthCheckResponse.ServingStatus;
import io.grpc.protobuf.services.HealthStatusManager;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.springframework.context.SmartLifecycle;

/**
 * Owns a gRPC server and its health service. The listener is plaintext: transport security belongs
 * to the platform and is not configured here.
 */
public class ManagedGrpcServer implements SmartLifecycle {
  private final ServerBuilder<?> builder;
  private final BindableService service;
  private final Logger log;
  private final Duration shutdownGrace;
  private final HealthStatusManager health = new HealthStatusManager();
  private Server server;

  /** {@code log} is the logger of the owning server. */
  public record Settings(Logger log, int maxInboundMessageBytes, Duration shutdownGrace) {}

  protected ManagedGrpcServer(
      ServerBuilder<?> builder,
      BindableService service,
      ServerInterceptor interceptor,
      Settings settings) {
    this.builder = builder;
    this.service = service;
    this.log = settings.log();
    this.shutdownGrace = settings.shutdownGrace();
    // The health service stays outside the credential check: probes carry no credential.
    builder
        .addService(ServerInterceptors.intercept(service, interceptor))
        .addService(health.getHealthService())
        .maxInboundMessageSize(settings.maxInboundMessageBytes());
  }

  @Override
  public synchronized void start() {
    if (server != null) {
      return;
    }
    try {
      server = builder.build().start();
    } catch (IOException failure) {
      log.atError()
          .addKeyValue("operation", "grpc_server_start")
          .addKeyValue("error_code", "GRPC_START_FAILED")
          .log("gRPC server cannot start: {}", failure.getClass().getSimpleName());
      throw new UncheckedIOException("gRPC server cannot start", failure);
    }
    setHealth(ServingStatus.SERVING);
    log.atInfo()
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
    log.atInfo().addKeyValue("operation", "grpc_server_stop").log("gRPC server stopped");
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
