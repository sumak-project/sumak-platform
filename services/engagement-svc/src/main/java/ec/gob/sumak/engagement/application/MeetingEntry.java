package ec.gob.sumak.engagement.application;

import ec.gob.sumak.engagement.domain.Meeting;
import java.util.Objects;

/** A meeting as returned to a reader, with whether the reading citizen confirmed attendance. */
public record MeetingEntry(Meeting meeting, boolean attended) {
  public MeetingEntry {
    Objects.requireNonNull(meeting, "meeting");
  }
}
