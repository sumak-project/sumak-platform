package ec.gob.sumak.engagement.application;

import ec.gob.sumak.engagement.application.port.MeetingAttendance;
import ec.gob.sumak.engagement.application.port.MeetingRepository;
import ec.gob.sumak.engagement.application.port.UnitOfWork;
import ec.gob.sumak.engagement.domain.MeetingStatus;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Command side: a citizen confirms attendance at a PUBLISHED meeting. Naturally idempotent: the
 * attendee reference (an opaque account reference, no personal data) is unique per meeting, so a
 * repeat changes nothing and returns the same count. The attendee is never logged.
 */
public final class ConfirmAttendanceService {
  private static final Logger LOG = LoggerFactory.getLogger(ConfirmAttendanceService.class);

  private final MeetingRepository meetings;
  private final MeetingAttendance attendance;
  private final UnitOfWork unitOfWork;
  private final Clock clock;

  public ConfirmAttendanceService(
      MeetingRepository meetings,
      MeetingAttendance attendance,
      UnitOfWork unitOfWork,
      Clock clock) {
    this.meetings = meetings;
    this.attendance = attendance;
    this.unitOfWork = unitOfWork;
    this.clock = clock;
  }

  public AttendanceReceipt confirm(UUID meetingId, UUID attendeeRef) {
    return unitOfWork.execute(() -> confirmInTransaction(meetingId, attendeeRef));
  }

  private AttendanceReceipt confirmInTransaction(UUID meetingId, UUID attendeeRef) {
    meetings
        .findById(meetingId)
        .filter(m -> m.status() == MeetingStatus.PUBLISHED)
        .orElseThrow(
            () -> {
              LOG.atWarn()
                  .addKeyValue("operation", "confirm_attendance")
                  .addKeyValue("error_code", "MEETING_NOT_FOUND")
                  .log("meeting {} is not open for attendance", meetingId);
              return new MeetingNotFoundException();
            });
    // The count is read after the write so concurrent confirmations are included.
    boolean recorded =
        attendance.confirm(meetingId, attendeeRef, clock.instant().truncatedTo(ChronoUnit.MICROS));
    int count =
        meetings.findById(meetingId).orElseThrow(MeetingNotFoundException::new).attendanceCount();
    LOG.atInfo()
        .addKeyValue("operation", "confirm_attendance")
        .log("attendance for meeting {} recorded={}", meetingId, recorded);
    return new AttendanceReceipt(meetingId, count);
  }
}
