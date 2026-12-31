package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.bffadmin.backend.CallContext;
import ec.gob.sumak.bffadmin.engagement.EngagementAdminGate;
import ec.gob.sumak.bffadmin.engagement.EngagementBackend;
import java.util.function.Supplier;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;
import reactor.core.publisher.Mono;

/**
 * Engagement (meetings and actas) operations. Reading PUBLISHED meetings and confirming attendance
 * are open to every authenticated caller (the citizen app): they use the published-only RPCs and
 * the attendee is the verified token subject. Reading other statuses and every administration
 * mutation first pass {@link EngagementAdminGate}; a rejected caller fails before its arguments are
 * mapped and never reaches a backend.
 */
@Controller
class MeetingController {
  private final EngagementBackend backend;
  private final EngagementAdminGate gate;

  MeetingController(EngagementBackend backend, EngagementAdminGate gate) {
    this.backend = backend;
    this.gate = gate;
  }

  @QueryMapping
  Mono<MeetingViews.Page> meetings(
      @Argument int pageSize,
      @Argument String pageToken,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(
            caller, () -> MeetingRequests.listPublished(caller, pageSize, pageToken))
        .flatMap(request -> backend.listPublishedMeetings(caller, request))
        .map(MeetingViews::page);
  }

  @QueryMapping
  Mono<MeetingViews.Meeting> meeting(
      @Argument String id, @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> MeetingRequests.getPublished(caller, id))
        .flatMap(request -> backend.getPublishedMeeting(caller, request))
        .map(MeetingViews::meeting);
  }

  @QueryMapping
  Mono<MeetingViews.Page> managedMeetings(
      @Argument String status,
      @Argument int pageSize,
      @Argument String pageToken,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return admin(caller, () -> MeetingRequests.list(status, pageSize, pageToken))
        .flatMap(request -> backend.listMeetings(caller, request))
        .map(MeetingViews::page);
  }

  @QueryMapping
  Mono<MeetingViews.Meeting> managedMeeting(
      @Argument String id, @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return admin(caller, () -> MeetingRequests.get(id))
        .flatMap(request -> backend.getMeeting(caller, request))
        .map(MeetingViews::meeting);
  }

  @MutationMapping
  Mono<MeetingViews.Command> createMeeting(
      @Argument MeetingRequests.CreateInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return admin(caller, () -> MeetingRequests.create(input))
        .flatMap(request -> backend.createMeeting(caller, request))
        .map(MeetingViews::command);
  }

  @MutationMapping
  Mono<MeetingViews.Command> updateMeeting(
      @Argument MeetingRequests.UpdateInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return admin(caller, () -> MeetingRequests.update(input))
        .flatMap(request -> backend.updateMeeting(caller, request))
        .map(MeetingViews::command);
  }

  @MutationMapping
  Mono<MeetingViews.Command> publishMeeting(
      @Argument MeetingRequests.CommandInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return admin(caller, () -> MeetingRequests.command(input))
        .flatMap(request -> backend.publishMeeting(caller, request))
        .map(MeetingViews::command);
  }

  @MutationMapping
  Mono<MeetingViews.Command> cancelMeeting(
      @Argument MeetingRequests.CommandInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return admin(caller, () -> MeetingRequests.command(input))
        .flatMap(request -> backend.cancelMeeting(caller, request))
        .map(MeetingViews::command);
  }

  @MutationMapping
  Mono<MeetingViews.Command> setMeetingActa(
      @Argument MeetingRequests.SetActaInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return admin(caller, () -> MeetingRequests.setActa(input))
        .flatMap(request -> backend.setMeetingActa(caller, request))
        .map(MeetingViews::command);
  }

  @MutationMapping
  Mono<MeetingViews.Command> publishMeetingActa(
      @Argument MeetingRequests.CommandInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return admin(caller, () -> MeetingRequests.command(input))
        .flatMap(request -> backend.publishMeetingActa(caller, request))
        .map(MeetingViews::command);
  }

  @MutationMapping
  Mono<MeetingViews.Attendance> confirmMeetingAttendance(
      @Argument String meetingId, @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> MeetingRequests.confirm(caller, meetingId))
        .flatMap(request -> backend.confirmMeetingAttendance(caller, request))
        .map(MeetingViews::attendance);
  }

  /** Authenticates, maps the arguments, then requires the engagement administration role. */
  private <T> Mono<T> admin(CallContext caller, Supplier<T> request) {
    return Authenticated.request(caller, request)
        .flatMap(mapped -> gate.require(caller).thenReturn(mapped));
  }
}
