package ec.gob.sumak.engagement.adapter.out;

import ec.gob.sumak.engagement.application.port.MeetingCatalog;
import ec.gob.sumak.engagement.domain.Meeting;
import ec.gob.sumak.engagement.domain.MeetingStatus;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/** Read adapter of the meetings with their acta blocks and the attendance flags. */
public final class PostgresMeetingCatalog implements MeetingCatalog {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresMeetingCatalog.class);
  private static final String PUBLISHED_ORDER =
      "WHERE status = 'PUBLISHED' ORDER BY (scheduled_at < ?),"
          + " CASE WHEN scheduled_at >= ? THEN scheduled_at END ASC, scheduled_at DESC, id"
          + " LIMIT ? OFFSET ?";

  private final JdbcTemplate jdbc;
  private final MeetingRows rows;

  public PostgresMeetingCatalog(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
    this.rows = new MeetingRows(jdbc);
  }

  @Override
  public List<Meeting> list(Optional<MeetingStatus> status, int limit, int offset) {
    return Statements.run(
        LOG,
        "store_list_meetings",
        () ->
            status
                .map(
                    s ->
                        rows.load(
                            "WHERE status = ? " + MeetingRows.ORDER + " LIMIT ? OFFSET ?",
                            s.name(),
                            limit,
                            offset))
                .orElseGet(
                    () -> rows.load(MeetingRows.ORDER + " LIMIT ? OFFSET ?", limit, offset)));
  }

  @Override
  public List<Meeting> listPublished(Instant now, int limit, int offset) {
    var at = Statements.utc(now);
    return Statements.run(
        LOG,
        "store_list_published_meetings",
        () -> rows.load(PUBLISHED_ORDER, at, at, limit, offset));
  }

  @Override
  public Optional<Meeting> find(UUID id) {
    return Statements.run(
        LOG, "store_find_meeting", () -> rows.load("WHERE id = ?", id).stream().findFirst());
  }

  @Override
  public Set<UUID> attendedBy(UUID attendee, Collection<UUID> meetingIds) {
    if (meetingIds.isEmpty()) {
      return Set.of();
    }
    return Statements.run(
        LOG,
        "store_attended_meetings",
        () -> {
          var ids = meetingIds.toArray(UUID[]::new);
          var found = new HashSet<UUID>();
          jdbc.query(
              con -> {
                var statement =
                    con.prepareStatement(
                        "SELECT meeting_id FROM meeting_attendance"
                            + " WHERE attendee_ref = ? AND meeting_id = ANY (?)");
                statement.setObject(1, attendee);
                statement.setArray(2, con.createArrayOf("uuid", ids));
                return statement;
              },
              rs -> {
                found.add(rs.getObject("meeting_id", UUID.class));
              });
          return found;
        });
  }
}
