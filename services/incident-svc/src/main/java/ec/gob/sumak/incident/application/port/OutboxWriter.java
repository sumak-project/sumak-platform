package ec.gob.sumak.incident.application.port;

import ec.gob.sumak.incident.domain.GeoPoint;
import ec.gob.sumak.incident.domain.Incident;

/** Appends incident facts to the outbox, in the transaction of the state change. */
public interface OutboxWriter {
  /** The only fact that carries the point. */
  void incidentReported(Incident incident, GeoPoint location);

  void statusChanged(Incident incident);
}
