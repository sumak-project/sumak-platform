package ec.gob.sumak.incident.application;

import ec.gob.sumak.incident.domain.Incident;
import java.util.List;

/** One page; {@code nextCursor} is empty on the last one. */
public record IncidentPage(List<Incident> items, String nextCursor) {}
