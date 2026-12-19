package ec.gob.sumak.incident.application;

import ec.gob.sumak.incident.application.port.IncidentStore;
import ec.gob.sumak.incident.domain.Incident;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Owner-only reads: another account's incident is indistinguishable from a missing one. */
public final class IncidentQueryService {
  public static final int DEFAULT_PAGE = 20;
  public static final int MAX_PAGE = 50;
  private static final Logger LOG = LoggerFactory.getLogger(IncidentQueryService.class);

  private final IncidentStore incidents;

  public IncidentQueryService(IncidentStore incidents) {
    this.incidents = incidents;
  }

  public Incident get(UUID accountRef, UUID incidentId) {
    LOG.atDebug().addKeyValue("operation", "get_incident").log("Reading incident {}", incidentId);
    return incidents.findOwned(accountRef, incidentId).orElseThrow(IncidentNotFoundException::new);
  }

  /** {@code first} 0 means the default page size. */
  public IncidentPage myIncidents(UUID accountRef, int first, String after) {
    if (first < 0 || first > MAX_PAGE) {
      throw new IllegalArgumentException("first must be between 1 and " + MAX_PAGE);
    }
    int size = first == 0 ? DEFAULT_PAGE : first;
    var rows = incidents.listOwned(accountRef, PageCursor.decode(after), size + 1);
    var items = rows.size() > size ? rows.subList(0, size) : rows;
    var next = "";
    if (rows.size() > size) {
      var last = items.get(size - 1);
      next = PageCursor.encode(new IncidentStore.Position(last.createdAt(), last.id()));
    }
    LOG.atDebug()
        .addKeyValue("operation", "my_incidents")
        .log("Page with {} incident(s)", items.size());
    return new IncidentPage(items, next);
  }
}
