package ec.gob.sumak.engagement.adapter.in;

import ec.gob.sumak.contracts.engagement.v1.AttendanceResponse;
import ec.gob.sumak.contracts.engagement.v1.ConfirmMeetingAttendanceRequest;
import ec.gob.sumak.contracts.engagement.v1.CreateMeetingRequest;
import ec.gob.sumak.contracts.engagement.v1.GetMeetingRequest;
import ec.gob.sumak.contracts.engagement.v1.GetPublishedMeetingRequest;
import ec.gob.sumak.contracts.engagement.v1.ListMeetingsRequest;
import ec.gob.sumak.contracts.engagement.v1.ListMeetingsResponse;
import ec.gob.sumak.contracts.engagement.v1.ListPublishedMeetingsRequest;
import ec.gob.sumak.contracts.engagement.v1.MeetingCommandRequest;
import ec.gob.sumak.contracts.engagement.v1.MeetingCommandResponse;
import ec.gob.sumak.contracts.engagement.v1.MeetingView;
import ec.gob.sumak.contracts.engagement.v1.SetMeetingActaRequest;
import ec.gob.sumak.contracts.engagement.v1.UpdateMeetingRequest;
import ec.gob.sumak.engagement.application.ConfirmAttendanceService;
import ec.gob.sumak.engagement.application.CreateMeetingCommand;
import ec.gob.sumak.engagement.application.CreateMeetingService;
import ec.gob.sumak.engagement.application.ManageMeetingActaService;
import ec.gob.sumak.engagement.application.ManageMeetingService;
import ec.gob.sumak.engagement.application.MeetingCommand;
import ec.gob.sumak.engagement.application.MeetingQueryService;
import ec.gob.sumak.engagement.application.SetMeetingActaCommand;
import ec.gob.sumak.engagement.application.UpdateMeetingCommand;
import ec.gob.sumak.engagement.domain.MeetingStatus;
import ec.gob.sumak.support.GrpcCalls;
import io.grpc.stub.StreamObserver;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * Meeting side of {@code sumak.engagement.v1.EngagementService}, delegated to by {@link
 * EngagementGrpcService}. Titles, texts and the attendee reference are never logged. A malformed
 * UUID, an unknown status or block kind and an out-of-range page are {@code INVALID_ARGUMENT}.
 */
final class MeetingGrpcOperations {
  private final CreateMeetingService creation;
  private final ManageMeetingService management;
  private final ManageMeetingActaService actas;
  private final MeetingQueryService queries;
  private final ConfirmAttendanceService attendance;
  private final GrpcCalls calls;

  MeetingGrpcOperations(
      CreateMeetingService creation,
      ManageMeetingService management,
      ManageMeetingActaService actas,
      MeetingQueryService queries,
      ConfirmAttendanceService attendance,
      GrpcCalls calls) {
    this.creation = creation;
    this.management = management;
    this.actas = actas;
    this.queries = queries;
    this.attendance = attendance;
    this.calls = calls;
  }

  void create(CreateMeetingRequest request, StreamObserver<MeetingCommandResponse> out) {
    calls.handle(
        "CreateMeeting",
        out,
        () ->
            MeetingMapper.response(
                creation.create(
                    new CreateMeetingCommand(
                        uuid(request.getCommandId(), "command_id"),
                        MeetingMapper.content(request.getContent())))));
  }

  void update(UpdateMeetingRequest request, StreamObserver<MeetingCommandResponse> out) {
    calls.handle(
        "UpdateMeeting",
        out,
        () ->
            MeetingMapper.response(
                management.update(
                    new UpdateMeetingCommand(
                        uuid(request.getCommandId(), "command_id"),
                        uuid(request.getMeetingId(), "meeting_id"),
                        request.getExpectedVersion(),
                        MeetingMapper.content(request.getContent())))));
  }

  void setActa(SetMeetingActaRequest request, StreamObserver<MeetingCommandResponse> out) {
    calls.handle(
        "SetMeetingActa",
        out,
        () ->
            MeetingMapper.response(
                actas.setActa(
                    new SetMeetingActaCommand(
                        uuid(request.getCommandId(), "command_id"),
                        uuid(request.getMeetingId(), "meeting_id"),
                        request.getExpectedVersion(),
                        MeetingMapper.acta(request.getActa())))));
  }

  void publish(MeetingCommandRequest request, StreamObserver<MeetingCommandResponse> out) {
    command("PublishMeeting", request, out, management::publish);
  }

  void cancel(MeetingCommandRequest request, StreamObserver<MeetingCommandResponse> out) {
    command("CancelMeeting", request, out, management::cancel);
  }

  void publishActa(MeetingCommandRequest request, StreamObserver<MeetingCommandResponse> out) {
    command("PublishMeetingActa", request, out, actas::publishActa);
  }

  void list(ListMeetingsRequest request, StreamObserver<ListMeetingsResponse> out) {
    calls.handle(
        "ListMeetings",
        out,
        () -> {
          var status =
              request.getStatus().isEmpty()
                  ? Optional.<MeetingStatus>empty()
                  : Optional.of(MeetingStatus.valueOf(request.getStatus()));
          return MeetingMapper.page(
              queries.list(status, request.getPageSize(), request.getPageToken()));
        });
  }

  void get(GetMeetingRequest request, StreamObserver<MeetingView> out) {
    calls.handle(
        "GetMeeting",
        out,
        () -> MeetingMapper.view(queries.get(uuid(request.getMeetingId(), "meeting_id"))));
  }

  void listPublished(
      ListPublishedMeetingsRequest request, StreamObserver<ListMeetingsResponse> out) {
    calls.handle(
        "ListPublishedMeetings",
        out,
        () ->
            MeetingMapper.page(
                queries.listPublished(
                    uuid(request.getAttendeeRef(), "attendee_ref"),
                    request.getPageSize(),
                    request.getPageToken())));
  }

  void getPublished(GetPublishedMeetingRequest request, StreamObserver<MeetingView> out) {
    calls.handle(
        "GetPublishedMeeting",
        out,
        () ->
            MeetingMapper.view(
                queries.getPublished(
                    uuid(request.getMeetingId(), "meeting_id"),
                    uuid(request.getAttendeeRef(), "attendee_ref"))));
  }

  void confirmAttendance(
      ConfirmMeetingAttendanceRequest request, StreamObserver<AttendanceResponse> out) {
    calls.handle(
        "ConfirmMeetingAttendance",
        out,
        () ->
            MeetingMapper.response(
                attendance.confirm(
                    uuid(request.getMeetingId(), "meeting_id"),
                    uuid(request.getAttendeeRef(), "attendee_ref"))));
  }

  private void command(
      String operation,
      MeetingCommandRequest request,
      StreamObserver<MeetingCommandResponse> out,
      Function<MeetingCommand, ec.gob.sumak.engagement.application.MeetingReceipt> action) {
    calls.handle(
        operation,
        out,
        () ->
            MeetingMapper.response(
                action.apply(
                    new MeetingCommand(
                        uuid(request.getCommandId(), "command_id"),
                        uuid(request.getMeetingId(), "meeting_id"),
                        request.getExpectedVersion()))));
  }

  private static UUID uuid(String value, String field) {
    try {
      return UUID.fromString(value);
    } catch (IllegalArgumentException invalid) {
      throw new IllegalArgumentException(field + " is not a UUID", invalid);
    }
  }
}
