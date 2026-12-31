package ec.gob.sumak.engagement.adapter.out;

import ec.gob.sumak.engagement.application.port.MeetingAttendance;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/** {@code meeting_attendance} plus the denormalized count on {@code meeting}. */
public final class PostgresMeetingAttendance implements MeetingAttendance {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresMeetingAttendance.class);

  private final JdbcTemplate jdbc;

  public PostgresMeetingAttendance(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /**
   * Inserts the confirmation once ({@code ON CONFLICT DO NOTHING}) and, only when it was new, adds
   * one to the count in the same transaction. The meeting row version does not change.
   */
  @Override
  public boolean confirm(UUID meetingId, UUID attendeeRef, Instant at) {
    return Statements.run(
        LOG,
        "store_confirm_attendance",
        () -> {
          int inserted =
              jdbc.update(
                  "INSERT INTO meeting_attendance (meeting_id, attendee_ref, confirmed_at)"
                      + " VALUES (?, ?, ?) ON CONFLICT DO NOTHING",
                  meetingId,
                  attendeeRef,
                  Statements.utc(at));
          if (inserted == 1) {
            jdbc.update(
                "UPDATE meeting SET attendance_count = attendance_count + 1 WHERE id = ?",
                meetingId);
          }
          LOG.atDebug()
              .addKeyValue("operation", "store_confirm_attendance")
              .log("attendance for meeting {} recorded={}", meetingId, inserted == 1);
          return inserted == 1;
        });
  }
}
