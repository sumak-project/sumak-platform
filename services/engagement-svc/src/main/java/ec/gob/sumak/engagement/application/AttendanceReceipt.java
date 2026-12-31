package ec.gob.sumak.engagement.application;

import java.util.UUID;

/** Outcome of an attendance confirmation: always confirmed, with the meeting's current count. */
public record AttendanceReceipt(UUID meetingId, int attendanceCount) {}
