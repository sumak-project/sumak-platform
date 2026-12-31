package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.bffadmin.ApiError;
import ec.gob.sumak.bffadmin.backend.CallContext;
import ec.gob.sumak.contracts.engagement.v1.ActaBlockContent;
import ec.gob.sumak.contracts.engagement.v1.ActaContent;
import ec.gob.sumak.contracts.engagement.v1.ConfirmMeetingAttendanceRequest;
import ec.gob.sumak.contracts.engagement.v1.CreateMeetingRequest;
import ec.gob.sumak.contracts.engagement.v1.GetMeetingRequest;
import ec.gob.sumak.contracts.engagement.v1.GetPublishedMeetingRequest;
import ec.gob.sumak.contracts.engagement.v1.ListMeetingsRequest;
import ec.gob.sumak.contracts.engagement.v1.ListPublishedMeetingsRequest;
import ec.gob.sumak.contracts.engagement.v1.MeetingCommandRequest;
import ec.gob.sumak.contracts.engagement.v1.MeetingContent;
import ec.gob.sumak.contracts.engagement.v1.SetMeetingActaRequest;
import ec.gob.sumak.contracts.engagement.v1.UpdateMeetingRequest;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Translates meeting GraphQL arguments into engagement-svc requests. Only the shape of values is
 * checked here (UUIDs, versions, page bounds, list bound); texts, dates and the meeting state
 * belong to engagement-svc. The attendee reference of the citizen operations is always the {@code
 * sub} of the verified token, never an argument.
 */
final class MeetingRequests {
  private static final Set<String> STATUSES = Set.of("DRAFT", "PUBLISHED", "CANCELLED");

  record ContentInput(
      EngagementRequests.LocalizedTextInput tag,
      EngagementRequests.LocalizedTextInput title,
      EngagementRequests.LocalizedTextInput location,
      Instant scheduledAt,
      boolean urgent) {}

  record ActaBlockInput(String kind, EngagementRequests.LocalizedTextInput text) {}

  record ActaInput(List<ActaBlockInput> blocks, String mediaFileId) {}

  record CreateInput(String commandId, ContentInput content) {}

  record UpdateInput(
      String commandId, String meetingId, int expectedVersion, ContentInput content) {}

  record SetActaInput(String commandId, String meetingId, int expectedVersion, ActaInput acta) {}

  record CommandInput(String commandId, String meetingId, int expectedVersion) {}

  private MeetingRequests() {}

  static ListPublishedMeetingsRequest listPublished(
      CallContext caller, int pageSize, String pageToken) {
    return ListPublishedMeetingsRequest.newBuilder()
        .setPageSize(pageSize(pageSize))
        .setPageToken(token(pageToken))
        .setAttendeeRef(Wire.subject(caller))
        .build();
  }

  static GetPublishedMeetingRequest getPublished(CallContext caller, String id) {
    return GetPublishedMeetingRequest.newBuilder()
        .setMeetingId(Wire.uuid(id))
        .setAttendeeRef(Wire.subject(caller))
        .build();
  }

  static ListMeetingsRequest list(String status, int pageSize, String pageToken) {
    if (status != null && !STATUSES.contains(status)) {
      throw new ApiError(ApiError.Code.VALIDATION_FAILED);
    }
    return ListMeetingsRequest.newBuilder()
        .setStatus(status == null ? "" : status)
        .setPageSize(pageSize(pageSize))
        .setPageToken(token(pageToken))
        .build();
  }

  static GetMeetingRequest get(String id) {
    return GetMeetingRequest.newBuilder().setMeetingId(Wire.uuid(id)).build();
  }

  static ConfirmMeetingAttendanceRequest confirm(CallContext caller, String meetingId) {
    return ConfirmMeetingAttendanceRequest.newBuilder()
        .setMeetingId(Wire.uuid(meetingId))
        .setAttendeeRef(Wire.subject(caller))
        .build();
  }

  static CreateMeetingRequest create(CreateInput input) {
    return CreateMeetingRequest.newBuilder()
        .setCommandId(Wire.uuid(input.commandId()))
        .setContent(content(input.content()))
        .build();
  }

  static UpdateMeetingRequest update(UpdateInput input) {
    return UpdateMeetingRequest.newBuilder()
        .setCommandId(Wire.uuid(input.commandId()))
        .setMeetingId(Wire.uuid(input.meetingId()))
        .setExpectedVersion(version(input.expectedVersion()))
        .setContent(content(input.content()))
        .build();
  }

  static SetMeetingActaRequest setActa(SetActaInput input) {
    return SetMeetingActaRequest.newBuilder()
        .setCommandId(Wire.uuid(input.commandId()))
        .setMeetingId(Wire.uuid(input.meetingId()))
        .setExpectedVersion(version(input.expectedVersion()))
        .setActa(acta(input.acta()))
        .build();
  }

  static MeetingCommandRequest command(CommandInput input) {
    return MeetingCommandRequest.newBuilder()
        .setCommandId(Wire.uuid(input.commandId()))
        .setMeetingId(Wire.uuid(input.meetingId()))
        .setExpectedVersion(version(input.expectedVersion()))
        .build();
  }

  private static MeetingContent content(ContentInput input) {
    if (input == null || input.scheduledAt() == null) {
      throw new ApiError(ApiError.Code.VALIDATION_FAILED);
    }
    return MeetingContent.newBuilder()
        .setTag(text(input.tag()))
        .setTitle(text(input.title()))
        .setLocation(text(input.location()))
        .setScheduledAt(Wire.timestamp(input.scheduledAt()))
        .setUrgent(input.urgent())
        .build();
  }

  private static ActaContent acta(ActaInput input) {
    if (input == null
        || input.blocks() == null
        || input.blocks().size() > EngagementRequests.MAX_BLOCKS) {
      throw new ApiError(ApiError.Code.VALIDATION_FAILED);
    }
    var acta = ActaContent.newBuilder();
    input
        .blocks()
        .forEach(
            block ->
                acta.addBlocks(
                    ActaBlockContent.newBuilder()
                        .setKind(block.kind().toLowerCase(Locale.ROOT))
                        .setText(text(block.text()))));
    if (input.mediaFileId() != null) {
      acta.setMediaFileId(Wire.uuid(input.mediaFileId()));
    }
    return acta.build();
  }

  private static ec.gob.sumak.contracts.engagement.v1.LocalizedText text(
      EngagementRequests.LocalizedTextInput input) {
    var text = ec.gob.sumak.contracts.engagement.v1.LocalizedText.newBuilder().setEs(input.es());
    if (input.ki() != null) {
      text.setKi(input.ki());
    }
    return text.build();
  }

  private static int pageSize(int pageSize) {
    if (pageSize < 1 || pageSize > EngagementRequests.MAX_PAGE_SIZE) {
      throw new ApiError(ApiError.Code.VALIDATION_FAILED);
    }
    return pageSize;
  }

  private static String token(String pageToken) {
    if (pageToken == null) {
      return "";
    }
    // An empty value means "first page" on the wire; refuse it so a cursor is never silently lost.
    if (pageToken.isEmpty() || pageToken.length() > 20) {
      throw new ApiError(ApiError.Code.VALIDATION_FAILED);
    }
    return pageToken;
  }

  private static long version(int expectedVersion) {
    if (expectedVersion < 1) {
      throw new ApiError(ApiError.Code.VALIDATION_FAILED);
    }
    return expectedVersion;
  }
}
