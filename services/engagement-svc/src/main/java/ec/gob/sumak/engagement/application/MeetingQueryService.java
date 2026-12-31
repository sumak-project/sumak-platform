package ec.gob.sumak.engagement.application;

import ec.gob.sumak.engagement.application.port.MeetingCatalog;
import ec.gob.sumak.engagement.domain.Meeting;
import ec.gob.sumak.engagement.domain.MeetingStatus;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Query side: lists and reads meetings. Changes nothing. The administrator reads see every status
 * and the whole acta; the published reads can never return a DRAFT or CANCELLED meeting, hide an
 * unpublished acta and tell whether the reading citizen confirmed attendance.
 */
public final class MeetingQueryService {
  private static final Logger LOG = LoggerFactory.getLogger(MeetingQueryService.class);

  private final MeetingCatalog catalog;
  private final Clock clock;

  public MeetingQueryService(MeetingCatalog catalog, Clock clock) {
    this.catalog = catalog;
    this.clock = clock;
  }

  public MeetingPage list(Optional<MeetingStatus> status, int pageSize, String pageToken) {
    PageTokens.requirePageSize(pageSize);
    int offset = PageTokens.offset(pageToken);
    var rows = catalog.list(status, pageSize + 1, offset);
    return page(rows, pageSize, offset, null, false);
  }

  public MeetingPage listPublished(UUID attendee, int pageSize, String pageToken) {
    PageTokens.requirePageSize(pageSize);
    int offset = PageTokens.offset(pageToken);
    var rows = catalog.listPublished(clock.instant(), pageSize + 1, offset);
    return page(rows, pageSize, offset, attendee, true);
  }

  public MeetingEntry get(UUID id) {
    return new MeetingEntry(catalog.find(id).orElseThrow(() -> notFound(id)), false);
  }

  public MeetingEntry getPublished(UUID id, UUID attendee) {
    var meeting =
        catalog
            .find(id)
            .filter(m -> m.status() == MeetingStatus.PUBLISHED)
            .orElseThrow(() -> notFound(id));
    return new MeetingEntry(
        meeting.forCitizens(), catalog.attendedBy(attendee, List.of(id)).contains(id));
  }

  private MeetingPage page(
      List<Meeting> rows, int pageSize, int offset, UUID attendee, boolean citizen) {
    boolean more = rows.size() > pageSize;
    var items = more ? rows.subList(0, pageSize) : rows;
    Set<UUID> attended =
        citizen && !items.isEmpty()
            ? catalog.attendedBy(attendee, items.stream().map(Meeting::id).toList())
            : Set.of();
    var entries =
        items.stream()
            .map(m -> new MeetingEntry(citizen ? m.forCitizens() : m, attended.contains(m.id())))
            .toList();
    LOG.atDebug()
        .addKeyValue("operation", "list_meetings")
        .log("{} meetings listed", entries.size());
    return new MeetingPage(entries, more ? Integer.toString(offset + pageSize) : "");
  }

  private static MeetingNotFoundException notFound(UUID id) {
    LOG.atWarn()
        .addKeyValue("operation", "get_meeting")
        .addKeyValue("error_code", "MEETING_NOT_FOUND")
        .log("meeting {} not found", id);
    return new MeetingNotFoundException();
  }
}
