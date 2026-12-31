package ec.gob.sumak.engagement.adapter.in;

import ec.gob.sumak.contracts.engagement.v1.ArchiveNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.AttendanceResponse;
import ec.gob.sumak.contracts.engagement.v1.ConfirmMeetingAttendanceRequest;
import ec.gob.sumak.contracts.engagement.v1.CreateMeetingRequest;
import ec.gob.sumak.contracts.engagement.v1.CreateNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.EngagementServiceGrpc;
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
import ec.gob.sumak.engagement.adapter.EngagementTelemetry;
import ec.gob.sumak.engagement.application.ArchiveNewsCommand;
import ec.gob.sumak.engagement.application.CreateNewsCommand;
import ec.gob.sumak.engagement.application.CreateNewsService;
import ec.gob.sumak.engagement.application.ManageNewsService;
import ec.gob.sumak.engagement.application.NewsPage;
import ec.gob.sumak.engagement.application.NewsQueryService;
import ec.gob.sumak.engagement.application.PublishNewsCommand;
import ec.gob.sumak.engagement.application.UpdateNewsCommand;
import ec.gob.sumak.engagement.domain.NewsStatus;
import ec.gob.sumak.support.GrpcCalls;
import io.grpc.stub.StreamObserver;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Inbound adapter of {@code sumak.engagement.v1.EngagementService}. The caller is authenticated by
 * the credential interceptor. Titles and texts are never logged. A malformed UUID, an unknown
 * status or block kind and an out-of-range page are {@code INVALID_ARGUMENT}. The published reads
 * can only return PUBLISHED articles.
 */
public final class EngagementGrpcService extends EngagementServiceGrpc.EngagementServiceImplBase {
  private static final Logger LOG = LoggerFactory.getLogger(EngagementGrpcService.class);
  private static final String SERVICE = "sumak.engagement.v1.EngagementService";

  private final CreateNewsService creation;
  private final ManageNewsService management;
  private final NewsQueryService queries;
  private final MeetingGrpcOperations meetings;
  private final GrpcCalls calls;

  public EngagementGrpcService(
      CreateNewsService creation,
      ManageNewsService management,
      NewsQueryService queries,
      MeetingServices meetingServices,
      EngagementTelemetry telemetry) {
    this.creation = creation;
    this.management = management;
    this.queries = queries;
    this.calls = new GrpcCalls(LOG, SERVICE, telemetry, GrpcErrorMapper::toStatus);
    this.meetings =
        new MeetingGrpcOperations(
            meetingServices.creation(),
            meetingServices.management(),
            meetingServices.actas(),
            meetingServices.queries(),
            meetingServices.attendance(),
            calls);
  }

  @Override
  public void createNews(CreateNewsRequest request, StreamObserver<NewsCommandResponse> out) {
    calls.handle(
        "CreateNews",
        out,
        () ->
            NewsMapper.response(
                creation.create(
                    new CreateNewsCommand(
                        uuid(request.getCommandId(), "command_id"),
                        NewsMapper.content(request.getContent())))));
  }

  @Override
  public void updateNews(UpdateNewsRequest request, StreamObserver<NewsCommandResponse> out) {
    calls.handle(
        "UpdateNews",
        out,
        () ->
            NewsMapper.response(
                management.update(
                    new UpdateNewsCommand(
                        uuid(request.getCommandId(), "command_id"),
                        uuid(request.getNewsId(), "news_id"),
                        request.getExpectedVersion(),
                        NewsMapper.content(request.getContent())))));
  }

  @Override
  public void publishNews(PublishNewsRequest request, StreamObserver<NewsCommandResponse> out) {
    calls.handle(
        "PublishNews",
        out,
        () ->
            NewsMapper.response(
                management.publish(
                    new PublishNewsCommand(
                        uuid(request.getCommandId(), "command_id"),
                        uuid(request.getNewsId(), "news_id"),
                        request.getExpectedVersion()))));
  }

  @Override
  public void archiveNews(ArchiveNewsRequest request, StreamObserver<NewsCommandResponse> out) {
    calls.handle(
        "ArchiveNews",
        out,
        () ->
            NewsMapper.response(
                management.archive(
                    new ArchiveNewsCommand(
                        uuid(request.getCommandId(), "command_id"),
                        uuid(request.getNewsId(), "news_id"),
                        request.getExpectedVersion()))));
  }

  @Override
  public void listNews(ListNewsRequest request, StreamObserver<ListNewsResponse> out) {
    calls.handle(
        "ListNews",
        out,
        () -> {
          var status =
              request.getStatus().isEmpty()
                  ? Optional.<NewsStatus>empty()
                  : Optional.of(NewsStatus.valueOf(request.getStatus()));
          return page(queries.list(status, request.getPageSize(), request.getPageToken()));
        });
  }

  @Override
  public void getNews(GetNewsRequest request, StreamObserver<NewsView> out) {
    calls.handle(
        "GetNews", out, () -> NewsMapper.view(queries.get(uuid(request.getNewsId(), "news_id"))));
  }

  @Override
  public void listPublishedNews(
      ListPublishedNewsRequest request, StreamObserver<ListNewsResponse> out) {
    calls.handle(
        "ListPublishedNews",
        out,
        () -> page(queries.listPublished(request.getPageSize(), request.getPageToken())));
  }

  @Override
  public void getPublishedNews(GetNewsRequest request, StreamObserver<NewsView> out) {
    calls.handle(
        "GetPublishedNews",
        out,
        () -> NewsMapper.view(queries.getPublished(uuid(request.getNewsId(), "news_id"))));
  }

  @Override
  public void createMeeting(
      CreateMeetingRequest request, StreamObserver<MeetingCommandResponse> out) {
    meetings.create(request, out);
  }

  @Override
  public void updateMeeting(
      UpdateMeetingRequest request, StreamObserver<MeetingCommandResponse> out) {
    meetings.update(request, out);
  }

  @Override
  public void publishMeeting(
      MeetingCommandRequest request, StreamObserver<MeetingCommandResponse> out) {
    meetings.publish(request, out);
  }

  @Override
  public void cancelMeeting(
      MeetingCommandRequest request, StreamObserver<MeetingCommandResponse> out) {
    meetings.cancel(request, out);
  }

  @Override
  public void setMeetingActa(
      SetMeetingActaRequest request, StreamObserver<MeetingCommandResponse> out) {
    meetings.setActa(request, out);
  }

  @Override
  public void publishMeetingActa(
      MeetingCommandRequest request, StreamObserver<MeetingCommandResponse> out) {
    meetings.publishActa(request, out);
  }

  @Override
  public void listMeetings(ListMeetingsRequest request, StreamObserver<ListMeetingsResponse> out) {
    meetings.list(request, out);
  }

  @Override
  public void getMeeting(GetMeetingRequest request, StreamObserver<MeetingView> out) {
    meetings.get(request, out);
  }

  @Override
  public void listPublishedMeetings(
      ListPublishedMeetingsRequest request, StreamObserver<ListMeetingsResponse> out) {
    meetings.listPublished(request, out);
  }

  @Override
  public void getPublishedMeeting(
      GetPublishedMeetingRequest request, StreamObserver<MeetingView> out) {
    meetings.getPublished(request, out);
  }

  @Override
  public void confirmMeetingAttendance(
      ConfirmMeetingAttendanceRequest request, StreamObserver<AttendanceResponse> out) {
    meetings.confirmAttendance(request, out);
  }

  private static ListNewsResponse page(NewsPage page) {
    var response = ListNewsResponse.newBuilder().setNextPageToken(page.nextToken());
    page.items().forEach(a -> response.addItems(NewsMapper.view(a)));
    return response.build();
  }

  private static UUID uuid(String value, String field) {
    try {
      return UUID.fromString(value);
    } catch (IllegalArgumentException invalid) {
      throw new IllegalArgumentException(field + " is not a UUID", invalid);
    }
  }
}
