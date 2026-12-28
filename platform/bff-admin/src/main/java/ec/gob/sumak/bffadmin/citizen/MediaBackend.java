package ec.gob.sumak.bffadmin.citizen;

import com.google.common.util.concurrent.ListenableFuture;
import ec.gob.sumak.bffadmin.backend.CallContext;
import ec.gob.sumak.bffadmin.backend.GrpcClient;
import ec.gob.sumak.bffadmin.backend.ResilientCalls;
import ec.gob.sumak.contracts.media.v1.ConfirmMediaUploadRequest;
import ec.gob.sumak.contracts.media.v1.ConfirmMediaUploadResponse;
import ec.gob.sumak.contracts.media.v1.CreateUploadIntentRequest;
import ec.gob.sumak.contracts.media.v1.CreateUploadIntentResponse;
import ec.gob.sumak.contracts.media.v1.MediaServiceGrpc;
import ec.gob.sumak.contracts.media.v1.MediaServiceGrpc.MediaServiceFutureStub;
import ec.gob.sumak.contracts.media.v1.RefreshUploadIntentRequest;
import ec.gob.sumak.contracts.media.v1.RequestContext;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import io.opentelemetry.api.OpenTelemetry;
import java.time.Duration;
import java.util.function.BiFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

/**
 * Client of {@code sumak.media.v1.MediaService}. media-svc authorizes every upload with the roles
 * that identity holds for the forwarded caller token, so no service token exists here. Creating and
 * confirming are idempotent by {@code command_id}; refreshing the target of the same intent is safe
 * to repeat. All three therefore share the circuit breaker and the single retry on {@code
 * UNAVAILABLE}. Upload targets and signed headers are never logged here.
 */
public final class MediaBackend implements AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(MediaBackend.class);

  private final GrpcClient client;
  private final ResilientCalls resilience;

  MediaBackend(
      String target,
      Duration queryDeadline,
      Duration commandDeadline,
      OpenTelemetry telemetry,
      ResilienceTelemetry resilienceTelemetry) {
    this.client = new GrpcClient("media", target, queryDeadline, commandDeadline, telemetry);
    this.resilience = new ResilientCalls("media", resilienceTelemetry);
    LOG.atInfo().addKeyValue("operation", "configure_media_backend").log("media backend ready");
  }

  public Mono<CreateUploadIntentResponse> createUploadIntent(
      CallContext caller, CreateUploadIntentRequest.Builder request) {
    return call(
        "CREATE_UPLOAD_INTENT",
        caller,
        (stub, context) -> stub.createUploadIntent(request.setContext(context).build()));
  }

  public Mono<ConfirmMediaUploadResponse> confirmMediaUpload(
      CallContext caller, ConfirmMediaUploadRequest.Builder request) {
    return call(
        "CONFIRM_MEDIA_UPLOAD",
        caller,
        (stub, context) -> stub.confirmMediaUpload(request.setContext(context).build()));
  }

  public Mono<CreateUploadIntentResponse> refreshUploadIntent(
      CallContext caller, RefreshUploadIntentRequest.Builder request) {
    return call(
        "REFRESH_UPLOAD_INTENT",
        caller,
        (stub, context) -> stub.refreshUploadIntent(request.setContext(context).build()));
  }

  private <T> Mono<T> call(
      String operation,
      CallContext caller,
      BiFunction<MediaServiceFutureStub, RequestContext, ListenableFuture<T>> invocation) {
    var context = RequestContext.newBuilder().setRequestId(caller.requestId()).build();
    return resilience.idempotent(
        caller,
        () ->
            client.command(
                operation,
                caller,
                MediaServiceGrpc::newFutureStub,
                stub -> invocation.apply(stub, context)));
  }

  @Override
  public void close() {
    client.close();
  }
}
