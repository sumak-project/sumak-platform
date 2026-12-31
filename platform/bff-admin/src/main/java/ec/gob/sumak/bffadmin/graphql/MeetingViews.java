package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.contracts.engagement.v1.AttendanceResponse;
import ec.gob.sumak.contracts.engagement.v1.ListMeetingsResponse;
import ec.gob.sumak.contracts.engagement.v1.MeetingCommandResponse;
import ec.gob.sumak.contracts.engagement.v1.MeetingView;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

/**
 * Response types of the meeting part of the engagement contract, built from engagement-svc
 * messages. An empty optional Kichwa text becomes {@code null}; nothing is truncated or invented.
 */
final class MeetingViews {

  record Content(
      EngagementViews.LocalizedText tag,
      EngagementViews.LocalizedText title,
      EngagementViews.LocalizedText location,
      Instant scheduledAt,
      boolean urgent) {}

  record ActaBlock(String kind, EngagementViews.LocalizedText text) {}

  record Acta(List<ActaBlock> blocks, String mediaFileId) {}

  record Meeting(
      String meetingId,
      String status,
      Content content,
      Acta acta,
      Instant actaPublishedAt,
      Instant publishedAt,
      Instant updatedAt,
      int attendanceCount,
      boolean attended,
      int rowVersion) {}

  record Page(List<Meeting> items, String nextPageToken) {}

  record Command(String meetingId, String status, int rowVersion) {}

  record Attendance(String meetingId, boolean attended, int attendanceCount) {}

  private MeetingViews() {}

  static Meeting meeting(MeetingView source) {
    var c = source.getContent();
    return new Meeting(
        source.getMeetingId(),
        source.getStatus(),
        new Content(
            text(c.getTag()),
            text(c.getTitle()),
            text(c.getLocation()),
            // A missing time is not replaced by the epoch; the non-null field fails.
            c.hasScheduledAt() ? Wire.instant(c.getScheduledAt()) : null,
            c.getUrgent()),
        source.hasActa() ? acta(source.getActa()) : null,
        source.hasActaPublishedAt() ? Wire.instant(source.getActaPublishedAt()) : null,
        source.hasPublishedAt() ? Wire.instant(source.getPublishedAt()) : null,
        source.hasUpdatedAt() ? Wire.instant(source.getUpdatedAt()) : null,
        source.getAttendanceCount(),
        source.getAttended(),
        Wire.version(source.getRowVersion()));
  }

  static Page page(ListMeetingsResponse source) {
    return new Page(
        source.getItemsList().stream().map(MeetingViews::meeting).toList(),
        source.getNextPageToken().isEmpty() ? null : source.getNextPageToken());
  }

  static Command command(MeetingCommandResponse source) {
    return new Command(
        source.getMeetingId(), source.getStatus(), Wire.version(source.getRowVersion()));
  }

  static Attendance attendance(AttendanceResponse source) {
    return new Attendance(source.getMeetingId(), source.getAttended(), source.getAttendanceCount());
  }

  private static Acta acta(ec.gob.sumak.contracts.engagement.v1.ActaContent source) {
    return new Acta(
        source.getBlocksList().stream()
            .map(b -> new ActaBlock(b.getKind().toUpperCase(Locale.ROOT), text(b.getText())))
            .toList(),
        source.getMediaFileId().isEmpty() ? null : source.getMediaFileId());
  }

  private static EngagementViews.LocalizedText text(
      ec.gob.sumak.contracts.engagement.v1.LocalizedText source) {
    return new EngagementViews.LocalizedText(
        source.getEs(), source.getKi().isEmpty() ? null : source.getKi());
  }
}
