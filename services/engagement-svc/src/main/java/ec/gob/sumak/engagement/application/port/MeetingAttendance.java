package ec.gob.sumak.engagement.application.port;

import java.time.Instant;
import java.util.UUID;

/** Write side of the attendance confirmations; it joins the transaction of the use case. */
public interface MeetingAttendance {
  /**
   * Records the confirmation once and counts it on the meeting. Returns false when this attendee
   * had already confirmed (nothing changes).
   */
  boolean confirm(UUID meetingId, UUID attendeeRef, Instant at);
}
