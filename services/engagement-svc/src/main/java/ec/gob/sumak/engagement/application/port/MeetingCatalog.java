package ec.gob.sumak.engagement.application.port;

import ec.gob.sumak.engagement.domain.Meeting;
import ec.gob.sumak.engagement.domain.MeetingStatus;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Read side of the meetings (owner: engagement-svc only). */
public interface MeetingCatalog {
  /** Meetings in the status (all when empty), latest scheduled first. */
  List<Meeting> list(Optional<MeetingStatus> status, int limit, int offset);

  /** PUBLISHED meetings: those not yet past soonest first, then the past ones latest first. */
  List<Meeting> listPublished(Instant now, int limit, int offset);

  Optional<Meeting> find(UUID id);

  /** The subset of {@code meetingIds} the attendee confirmed. */
  Set<UUID> attendedBy(UUID attendee, Collection<UUID> meetingIds);
}
