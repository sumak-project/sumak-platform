package ec.gob.sumak.bffadmin.engagement;

import com.google.common.util.concurrent.ListenableFuture;
import ec.gob.sumak.bffadmin.ApiError;
import ec.gob.sumak.bffadmin.backend.CallContext;
import ec.gob.sumak.bffadmin.backend.GrpcClient;
import ec.gob.sumak.bffadmin.backend.ResilientCalls;
import ec.gob.sumak.contracts.engagement.v1.ArchiveNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.CreateNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.EngagementServiceGrpc;
import ec.gob.sumak.contracts.engagement.v1.EngagementServiceGrpc.EngagementServiceFutureStub;
import ec.gob.sumak.contracts.engagement.v1.GetNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.ListNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.ListNewsResponse;
import ec.gob.sumak.contracts.engagement.v1.ListPublishedNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.NewsCommandResponse;
import ec.gob.sumak.contracts.engagement.v1.NewsView;
import ec.gob.sumak.contracts.engagement.v1.PublishNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.UpdateNewsRequest;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import io.opentelemetry.api.OpenTelemetry;
import java.time.Duration;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

/**
 * Client of {@code sumak.engagement.v1.EngagementService}, authenticated with a service token.
 * engagement-svc trusts that credential, so the callers (the GraphQL controller and {@link
 * EngagementAdminGate}) decide who may read drafts and who may change anything. Every command
 * carries a client {@code command_id} that the service deduplicates, which is why commands share
 * the circuit breaker and the single retry on {@code UNAVAILABLE} with the reads. Without a token
 * no channel is opened and every operation answers {@code UNAVAILABLE}.
 */
public final class EngagementBackend implements AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(EngagementBackend.class);

  private final GrpcClient client;
  private final ResilientCalls resilience;

  EngagementBackend(
      String target,
      String serviceToken,
      Duration queryDeadline,
      Duration commandDeadline,
      OpenTelemetry telemetry,
      ResilienceTelemetry resilienceTelemetry) {
    if (serviceToken == null || serviceToken.isBlank()) {
      this.client = null;
      LOG.atWarn()
          .addKeyValue("operation", "configure_engagement_backend")
          .log("engagement service token not configured; its operations are unavailable");
    } else {
      this.client =
          new GrpcClient(
              "engagement",
              target,
              queryDeadline,
              commandDeadline,
              telemetry,
              serviceToken.strip());
    }
    this.resilience = new ResilientCalls("engagement", resilienceTelemetry);
  }

  public Mono<ListNewsResponse> listPublished(
      CallContext caller, ListPublishedNewsRequest request) {
    return call(false, "LIST_PUBLISHED_NEWS", caller, stub -> stub.listPublishedNews(request));
  }

  public Mono<NewsView> getPublished(CallContext caller, GetNewsRequest request) {
    return call(false, "GET_PUBLISHED_NEWS", caller, stub -> stub.getPublishedNews(request));
  }

  public Mono<ListNewsResponse> list(CallContext caller, ListNewsRequest request) {
    return call(false, "LIST_NEWS", caller, stub -> stub.listNews(request));
  }

  public Mono<NewsView> get(CallContext caller, GetNewsRequest request) {
    return call(false, "GET_NEWS", caller, stub -> stub.getNews(request));
  }

  public Mono<NewsCommandResponse> create(CallContext caller, CreateNewsRequest request) {
    return call(true, "CREATE_NEWS", caller, stub -> stub.createNews(request));
  }

  public Mono<NewsCommandResponse> update(CallContext caller, UpdateNewsRequest request) {
    return call(true, "UPDATE_NEWS", caller, stub -> stub.updateNews(request));
  }

  public Mono<NewsCommandResponse> publish(CallContext caller, PublishNewsRequest request) {
    return call(true, "PUBLISH_NEWS", caller, stub -> stub.publishNews(request));
  }

  public Mono<NewsCommandResponse> archive(CallContext caller, ArchiveNewsRequest request) {
    return call(true, "ARCHIVE_NEWS", caller, stub -> stub.archiveNews(request));
  }

  private <T> Mono<T> call(
      boolean command,
      String operation,
      CallContext caller,
      Function<EngagementServiceFutureStub, ListenableFuture<T>> invocation) {
    if (client == null) {
      LOG.atWarn()
          .addKeyValue("operation", operation)
          .addKeyValue("correlation_id", caller.correlationId())
          .addKeyValue("error_code", ApiError.Code.UNAVAILABLE.name())
          .log("engagement backend not configured");
      return Mono.error(new ApiError(ApiError.Code.UNAVAILABLE));
    }
    return resilience.idempotent(
        caller,
        () ->
            command
                ? client.command(
                    operation, caller, EngagementServiceGrpc::newFutureStub, invocation)
                : client.query(
                    operation, caller, EngagementServiceGrpc::newFutureStub, invocation));
  }

  @Override
  public void close() {
    if (client != null) {
      client.close();
    }
  }
}
