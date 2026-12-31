package ec.gob.sumak.bffadmin.engagement;

import com.google.common.util.concurrent.ListenableFuture;
import ec.gob.sumak.bffadmin.ApiError;
import ec.gob.sumak.bffadmin.backend.CallContext;
import ec.gob.sumak.bffadmin.backend.GrpcClient;
import ec.gob.sumak.bffadmin.backend.ResilientCalls;
import ec.gob.sumak.contracts.engagement.v1.ArchiveNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.AttendanceResponse;
import ec.gob.sumak.contracts.engagement.v1.ConfirmMeetingAttendanceRequest;
import ec.gob.sumak.contracts.engagement.v1.CreateMeetingRequest;
import ec.gob.sumak.contracts.engagement.v1.CreateNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.EngagementServiceGrpc;
import ec.gob.sumak.contracts.engagement.v1.EngagementServiceGrpc.EngagementServiceFutureStub;
import ec.gob.sumak.contracts.engagement.v1.GetMeetingRequest;
import ec.gob.sumak.contracts.engagement.v1.GetNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.GetPublishedMeetingRequest;
import ec.gob.sumak.contracts.engagement.v1.ListMeetingsRequest;
import ec.gob.sumak.contracts.engagement.v1.ListMeetingsResponse;
import ec.gob.sumak.contracts.engagement.v1.ListNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.ListNewsResponse;
import ec.gob.sumak.contracts.engagement.v1.ListPublishedMeetingsRequest;
import ec.gob.sumak.contracts.engagement.v1.ListPublishedNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.MeetingCommandRequest;
import ec.gob.sumak.contracts.engagement.v1.MeetingCommandResponse;
import ec.gob.sumak.contracts.engagement.v1.MeetingView;
import ec.gob.sumak.contracts.engagement.v1.NewsCommandResponse;
import ec.gob.sumak.contracts.engagement.v1.NewsView;
import ec.gob.sumak.contracts.engagement.v1.PublishNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.SetMeetingActaRequest;
import ec.gob.sumak.contracts.engagement.v1.UpdateMeetingRequest;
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

  public Mono<ListMeetingsResponse> listPublishedMeetings(
      CallContext caller, ListPublishedMeetingsRequest request) {
    return call(
        false, "LIST_PUBLISHED_MEETINGS", caller, stub -> stub.listPublishedMeetings(request));
  }

  public Mono<MeetingView> getPublishedMeeting(
      CallContext caller, GetPublishedMeetingRequest request) {
    return call(false, "GET_PUBLISHED_MEETING", caller, stub -> stub.getPublishedMeeting(request));
  }

  public Mono<ListMeetingsResponse> listMeetings(CallContext caller, ListMeetingsRequest request) {
    return call(false, "LIST_MEETINGS", caller, stub -> stub.listMeetings(request));
  }

  public Mono<MeetingView> getMeeting(CallContext caller, GetMeetingRequest request) {
    return call(false, "GET_MEETING", caller, stub -> stub.getMeeting(request));
  }

  public Mono<MeetingCommandResponse> createMeeting(
      CallContext caller, CreateMeetingRequest request) {
    return call(true, "CREATE_MEETING", caller, stub -> stub.createMeeting(request));
  }

  public Mono<MeetingCommandResponse> updateMeeting(
      CallContext caller, UpdateMeetingRequest request) {
    return call(true, "UPDATE_MEETING", caller, stub -> stub.updateMeeting(request));
  }

  public Mono<MeetingCommandResponse> publishMeeting(
      CallContext caller, MeetingCommandRequest request) {
    return call(true, "PUBLISH_MEETING", caller, stub -> stub.publishMeeting(request));
  }

  public Mono<MeetingCommandResponse> cancelMeeting(
      CallContext caller, MeetingCommandRequest request) {
    return call(true, "CANCEL_MEETING", caller, stub -> stub.cancelMeeting(request));
  }

  public Mono<MeetingCommandResponse> setMeetingActa(
      CallContext caller, SetMeetingActaRequest request) {
    return call(true, "SET_MEETING_ACTA", caller, stub -> stub.setMeetingActa(request));
  }

  public Mono<MeetingCommandResponse> publishMeetingActa(
      CallContext caller, MeetingCommandRequest request) {
    return call(true, "PUBLISH_MEETING_ACTA", caller, stub -> stub.publishMeetingActa(request));
  }

  /** Naturally idempotent by (meeting, attendee), so it shares the retry like the commands. */
  public Mono<AttendanceResponse> confirmMeetingAttendance(
      CallContext caller, ConfirmMeetingAttendanceRequest request) {
    return call(
        true, "CONFIRM_MEETING_ATTENDANCE", caller, stub -> stub.confirmMeetingAttendance(request));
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
