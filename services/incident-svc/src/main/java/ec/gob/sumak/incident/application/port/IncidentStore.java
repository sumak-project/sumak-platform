package ec.gob.sumak.incident.application.port;

import ec.gob.sumak.incident.domain.GeoPoint;
import ec.gob.sumak.incident.domain.Incident;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence of incidents and their transition history. */
public interface IncidentStore {
  /** Returns false when the reporter already used the client operation id. */
  boolean insert(Incident incident, GeoPoint location, String requestDigest);

  Optional<Reported> findByClientOperation(UUID reporterRef, UUID clientOperationId);

  /** Empty when the incident does not exist or belongs to another account. */
  Optional<Incident> findOwned(UUID reporterRef, UUID incidentId);

  /** Newest first; {@code after} is null for the first page. */
  List<Incident> listOwned(UUID reporterRef, Position after, int limit);

  /** Locks the row until the surrounding transaction ends. */
  Optional<Incident> lock(UUID incidentId);

  void update(Incident incident);

  void appendHistory(Transition transition);

  long countValidatingSince(Instant createdBefore);

  /** An incident with the digest of the report that created it. */
  record Reported(Incident incident, String requestDigest) {}

  /** Keyset position of the last item of a page. */
  record Position(Instant createdAt, UUID id) {}

  /** {@code from} is null for the creation. */
  record Transition(Incident to, String from, String reason, UUID actorRef) {}
}
