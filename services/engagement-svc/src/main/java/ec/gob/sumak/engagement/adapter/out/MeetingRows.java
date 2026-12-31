package ec.gob.sumak.engagement.adapter.out;

import ec.gob.sumak.engagement.domain.ActaBlock;
import ec.gob.sumak.engagement.domain.BlockKind;
import ec.gob.sumak.engagement.domain.LocalizedText;
import ec.gob.sumak.engagement.domain.Meeting;
import ec.gob.sumak.engagement.domain.MeetingActa;
import ec.gob.sumak.engagement.domain.MeetingContent;
import ec.gob.sumak.engagement.domain.MeetingStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Loads meetings with their ordered acta blocks (two statements, no per-meeting query). */
final class MeetingRows {
  /** Latest scheduled first (administration). */
  static final String ORDER = "ORDER BY scheduled_at DESC, id";

  private final JdbcTemplate jdbc;

  MeetingRows(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /** {@code tail} is the WHERE/ORDER/LIMIT text; every value travels as a bind argument. */
  List<Meeting> load(String tail, Object... args) {
    var heads =
        jdbc.query(
            "SELECT id, status, published_at, scheduled_at, created_at, updated_at, row_version,"
                + " tag_es, tag_ki, title_es, title_ki, location_es, location_ki, urgent,"
                + " attendance_count, acta_media_file_id, acta_published_at FROM meeting "
                + tail,
            (rs, row) -> new Head(rs),
            args);
    if (heads.isEmpty()) {
      return List.of();
    }
    var ids = heads.stream().map(Head::id).toArray(UUID[]::new);
    Map<UUID, List<ActaBlock>> blocks = new HashMap<>();
    jdbc.query(
        con -> {
          var statement =
              con.prepareStatement(
                  "SELECT meeting_id, kind, text_es, text_ki FROM meeting_acta_block"
                      + " WHERE meeting_id = ANY (?) ORDER BY meeting_id, position");
          statement.setArray(1, con.createArrayOf("uuid", ids));
          return statement;
        },
        rs -> {
          blocks
              .computeIfAbsent(rs.getObject("meeting_id", UUID.class), k -> new ArrayList<>())
              .add(
                  new ActaBlock(
                      BlockKind.valueOf(rs.getString("kind")),
                      new LocalizedText(rs.getString("text_es"), rs.getString("text_ki"))));
        });
    return heads.stream().map(h -> h.meeting(blocks.getOrDefault(h.id(), List.of()))).toList();
  }

  private record Head(
      UUID id,
      MeetingStatus status,
      Instant publishedAt,
      Instant scheduledAt,
      Instant createdAt,
      Instant updatedAt,
      long rowVersion,
      LocalizedText tag,
      LocalizedText title,
      LocalizedText location,
      boolean urgent,
      int attendanceCount,
      UUID mediaFile,
      Instant actaPublishedAt) {
    Head(ResultSet rs) throws SQLException {
      this(
          rs.getObject("id", UUID.class),
          MeetingStatus.valueOf(rs.getString("status")),
          instant(rs, "published_at"),
          instant(rs, "scheduled_at"),
          instant(rs, "created_at"),
          instant(rs, "updated_at"),
          rs.getLong("row_version"),
          new LocalizedText(rs.getString("tag_es"), rs.getString("tag_ki")),
          new LocalizedText(rs.getString("title_es"), rs.getString("title_ki")),
          new LocalizedText(rs.getString("location_es"), rs.getString("location_ki")),
          rs.getBoolean("urgent"),
          rs.getInt("attendance_count"),
          rs.getObject("acta_media_file_id", UUID.class),
          instant(rs, "acta_published_at"));
    }

    Meeting meeting(List<ActaBlock> blocks) {
      var acta = blocks.isEmpty() && mediaFile == null ? null : new MeetingActa(blocks, mediaFile);
      return Meeting.restore(
          id,
          new MeetingContent(tag, title, location, scheduledAt, urgent),
          acta,
          actaPublishedAt,
          status,
          publishedAt,
          createdAt,
          updatedAt,
          attendanceCount,
          rowVersion);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
      var value = rs.getObject(column, java.time.OffsetDateTime.class);
      return value == null ? null : value.toInstant();
    }
  }
}
