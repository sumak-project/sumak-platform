package ec.gob.sumak.engagement.adapter.in;

import com.google.protobuf.Timestamp;
import ec.gob.sumak.contracts.engagement.v1.ActaBlockContent;
import ec.gob.sumak.contracts.engagement.v1.ActaContent;
import ec.gob.sumak.contracts.engagement.v1.AttendanceResponse;
import ec.gob.sumak.contracts.engagement.v1.ListMeetingsResponse;
import ec.gob.sumak.contracts.engagement.v1.MeetingCommandResponse;
import ec.gob.sumak.contracts.engagement.v1.MeetingView;
import ec.gob.sumak.engagement.application.AttendanceReceipt;
import ec.gob.sumak.engagement.application.MeetingEntry;
import ec.gob.sumak.engagement.application.MeetingPage;
import ec.gob.sumak.engagement.application.MeetingReceipt;
import ec.gob.sumak.engagement.domain.ActaBlock;
import ec.gob.sumak.engagement.domain.BlockKind;
import ec.gob.sumak.engagement.domain.LocalizedText;
import ec.gob.sumak.engagement.domain.MeetingActa;
import ec.gob.sumak.engagement.domain.MeetingContent;
import java.time.Instant;
import java.util.UUID;

/** Converts between the meeting protobuf messages and the domain. Pure mapping, no logging. */
final class MeetingMapper {
  private MeetingMapper() {}

  static MeetingContent content(ec.gob.sumak.contracts.engagement.v1.MeetingContent source) {
    if (!source.hasScheduledAt()) {
      throw new IllegalArgumentException("scheduled_at is required");
    }
    var at = source.getScheduledAt();
    return new MeetingContent(
        text(source.getTag()),
        text(source.getTitle()),
        text(source.getLocation()),
        Instant.ofEpochSecond(at.getSeconds(), at.getNanos()),
        source.getUrgent());
  }

  static MeetingActa acta(ActaContent source) {
    var file = source.getMediaFileId();
    return new MeetingActa(
        source.getBlocksList().stream()
            .map(b -> new ActaBlock(BlockKind.parse(b.getKind()), text(b.getText())))
            .toList(),
        file.isEmpty() ? null : UUID.fromString(file));
  }

  static MeetingCommandResponse response(MeetingReceipt receipt) {
    return MeetingCommandResponse.newBuilder()
        .setMeetingId(receipt.meetingId().toString())
        .setStatus(receipt.status().name())
        .setRowVersion(receipt.rowVersion())
        .build();
  }

  static AttendanceResponse response(AttendanceReceipt receipt) {
    return AttendanceResponse.newBuilder()
        .setMeetingId(receipt.meetingId().toString())
        .setAttended(true)
        .setAttendanceCount(receipt.attendanceCount())
        .build();
  }

  static ListMeetingsResponse page(MeetingPage page) {
    var response = ListMeetingsResponse.newBuilder().setNextPageToken(page.nextToken());
    page.items().forEach(e -> response.addItems(view(e)));
    return response.build();
  }

  static MeetingView view(MeetingEntry entry) {
    var m = entry.meeting();
    var c = m.content();
    var view =
        MeetingView.newBuilder()
            .setMeetingId(m.id().toString())
            .setStatus(m.status().name())
            .setContent(
                ec.gob.sumak.contracts.engagement.v1.MeetingContent.newBuilder()
                    .setTag(text(c.tag()))
                    .setTitle(text(c.title()))
                    .setLocation(text(c.location()))
                    .setScheduledAt(timestamp(c.scheduledAt()))
                    .setUrgent(c.urgent()))
            .setUpdatedAt(timestamp(m.updatedAt()))
            .setAttendanceCount(m.attendanceCount())
            .setAttended(entry.attended())
            .setRowVersion(m.rowVersion());
    m.publishedAt().ifPresent(at -> view.setPublishedAt(timestamp(at)));
    m.actaPublishedAt().ifPresent(at -> view.setActaPublishedAt(timestamp(at)));
    m.acta().ifPresent(a -> view.setActa(acta(a)));
    return view.build();
  }

  private static ActaContent acta(MeetingActa a) {
    var message = ActaContent.newBuilder();
    a.blocks()
        .forEach(
            b ->
                message.addBlocks(
                    ActaBlockContent.newBuilder()
                        .setKind(b.kind().wireName())
                        .setText(text(b.text()))));
    a.mediaFileId().ifPresent(id -> message.setMediaFileId(id.toString()));
    return message.build();
  }

  private static LocalizedText text(ec.gob.sumak.contracts.engagement.v1.LocalizedText source) {
    return new LocalizedText(source.getEs(), source.getKi());
  }

  private static ec.gob.sumak.contracts.engagement.v1.LocalizedText text(LocalizedText source) {
    var message =
        ec.gob.sumak.contracts.engagement.v1.LocalizedText.newBuilder().setEs(source.es());
    if (source.ki() != null) {
      message.setKi(source.ki());
    }
    return message.build();
  }

  private static Timestamp timestamp(Instant at) {
    return Timestamp.newBuilder().setSeconds(at.getEpochSecond()).setNanos(at.getNano()).build();
  }
}
