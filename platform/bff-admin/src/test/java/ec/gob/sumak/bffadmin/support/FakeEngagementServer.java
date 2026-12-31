package ec.gob.sumak.bffadmin.support;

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
import io.grpc.stub.StreamObserver;

/** Loopback stand-in for engagement-svc (EngagementService). */
public final class FakeEngagementServer extends FakeGrpcServer {
  public FakeEngagementServer() {
    start(new Service());
  }

  private final class Service extends EngagementServiceGrpc.EngagementServiceImplBase {
    @Override
    public void createNews(CreateNewsRequest request, StreamObserver<NewsCommandResponse> out) {
      answer(request, out);
    }

    @Override
    public void updateNews(UpdateNewsRequest request, StreamObserver<NewsCommandResponse> out) {
      answer(request, out);
    }

    @Override
    public void publishNews(PublishNewsRequest request, StreamObserver<NewsCommandResponse> out) {
      answer(request, out);
    }

    @Override
    public void archiveNews(ArchiveNewsRequest request, StreamObserver<NewsCommandResponse> out) {
      answer(request, out);
    }

    @Override
    public void listNews(ListNewsRequest request, StreamObserver<ListNewsResponse> out) {
      answer(request, out);
    }

    @Override
    public void getNews(GetNewsRequest request, StreamObserver<NewsView> out) {
      answer(request, out);
    }

    @Override
    public void listPublishedNews(
        ListPublishedNewsRequest request, StreamObserver<ListNewsResponse> out) {
      answer(request, out);
    }

    @Override
    public void getPublishedNews(GetNewsRequest request, StreamObserver<NewsView> out) {
      answer(request, out);
    }

    @Override
    public void createMeeting(
        CreateMeetingRequest request, StreamObserver<MeetingCommandResponse> out) {
      answer(request, out);
    }

    @Override
    public void updateMeeting(
        UpdateMeetingRequest request, StreamObserver<MeetingCommandResponse> out) {
      answer(request, out);
    }

    @Override
    public void publishMeeting(
        MeetingCommandRequest request, StreamObserver<MeetingCommandResponse> out) {
      answer(request, out);
    }

    @Override
    public void cancelMeeting(
        MeetingCommandRequest request, StreamObserver<MeetingCommandResponse> out) {
      answer(request, out);
    }

    @Override
    public void setMeetingActa(
        SetMeetingActaRequest request, StreamObserver<MeetingCommandResponse> out) {
      answer(request, out);
    }

    @Override
    public void publishMeetingActa(
        MeetingCommandRequest request, StreamObserver<MeetingCommandResponse> out) {
      answer(request, out);
    }

    @Override
    public void listMeetings(
        ListMeetingsRequest request, StreamObserver<ListMeetingsResponse> out) {
      answer(request, out);
    }

    @Override
    public void getMeeting(GetMeetingRequest request, StreamObserver<MeetingView> out) {
      answer(request, out);
    }

    @Override
    public void listPublishedMeetings(
        ListPublishedMeetingsRequest request, StreamObserver<ListMeetingsResponse> out) {
      answer(request, out);
    }

    @Override
    public void getPublishedMeeting(
        GetPublishedMeetingRequest request, StreamObserver<MeetingView> out) {
      answer(request, out);
    }

    @Override
    public void confirmMeetingAttendance(
        ConfirmMeetingAttendanceRequest request, StreamObserver<AttendanceResponse> out) {
      answer(request, out);
    }
  }
}
