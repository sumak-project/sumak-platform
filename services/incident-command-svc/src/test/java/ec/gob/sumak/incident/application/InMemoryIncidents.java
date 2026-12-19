package ec.gob.sumak.incident.application;

import ec.gob.sumak.incident.application.port.CommandLog;
import ec.gob.sumak.incident.application.port.EventInbox;
import ec.gob.sumak.incident.application.port.IncidentStore;
import ec.gob.sumak.incident.application.port.OutboxWriter;
import ec.gob.sumak.incident.application.port.UnitOfWork;
import ec.gob.sumak.incident.domain.GeoPoint;
import ec.gob.sumak.incident.domain.Incident;
import ec.gob.sumak.incident.domain.IncidentStatus;
import ec.gob.sumak.messaging.JdbcInbox;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/** In-memory ports for unit tests; no rollback. */
public class InMemoryIncidents
    implements IncidentStore, CommandLog, EventInbox, OutboxWriter, UnitOfWork {
  public final Map<UUID, Reported> incidents = new LinkedHashMap<>();
  public final Map<String, Recorded> commands = new HashMap<>();
  public final Map<UUID, String> inbox = new HashMap<>();
  public final List<Transition> history = new ArrayList<>();
  public final List<Incident> reported = new ArrayList<>();
  public final List<Incident> statusChanges = new ArrayList<>();

  @Override
  public <T> T inTransaction(Supplier<T> work) {
    return work.get();
  }

  @Override
  public boolean insert(Incident incident, GeoPoint location, String requestDigest) {
    if (findByClientOperation(incident.reporterRef(), incident.clientOperationId()).isPresent()) {
      return false;
    }
    incidents.put(incident.id(), new Reported(incident, requestDigest));
    return true;
  }

  @Override
  public Optional<Reported> findByClientOperation(UUID reporterRef, UUID clientOperationId) {
    return incidents.values().stream()
        .filter(r -> r.incident().reporterRef().equals(reporterRef))
        .filter(r -> r.incident().clientOperationId().equals(clientOperationId))
        .findFirst();
  }

  @Override
  public Optional<Incident> findOwned(UUID reporterRef, UUID incidentId) {
    return lock(incidentId).filter(i -> i.reporterRef().equals(reporterRef));
  }

  @Override
  public List<Incident> listOwned(UUID reporterRef, Position after, int limit) {
    Comparator<Incident> order =
        Comparator.comparing(Incident::createdAt).thenComparing(i -> i.id().toString());
    return incidents.values().stream()
        .map(Reported::incident)
        .filter(i -> i.reporterRef().equals(reporterRef))
        .filter(
            i ->
                after == null
                    || i.createdAt().isBefore(after.createdAt())
                    || i.createdAt().equals(after.createdAt())
                        && i.id().toString().compareTo(after.id().toString()) < 0)
        .sorted(order.reversed())
        .limit(limit)
        .toList();
  }

  @Override
  public Optional<Incident> lock(UUID incidentId) {
    return Optional.ofNullable(incidents.get(incidentId)).map(Reported::incident);
  }

  @Override
  public void update(Incident incident) {
    incidents.put(
        incident.id(), new Reported(incident, incidents.get(incident.id()).requestDigest()));
  }

  @Override
  public void appendHistory(Transition transition) {
    history.add(transition);
  }

  @Override
  public long countValidatingSince(Instant createdBefore) {
    return incidents.values().stream()
        .map(Reported::incident)
        .filter(i -> i.status() == IncidentStatus.VALIDATING)
        .filter(i -> i.createdAt().isBefore(createdBefore))
        .count();
  }

  @Override
  public Optional<Recorded> claim(
      UUID reporterRef, UUID commandId, String digest, UUID resourceRef) {
    return Optional.ofNullable(
        commands.putIfAbsent(reporterRef + "/" + commandId, new Recorded(digest, resourceRef)));
  }

  @Override
  public void repoint(UUID reporterRef, UUID commandId, UUID resourceRef) {
    commands.computeIfPresent(
        reporterRef + "/" + commandId, (key, old) -> new Recorded(old.digest(), resourceRef));
  }

  @Override
  public JdbcInbox.Registration register(UUID eventId, String eventType, String payloadDigest) {
    var recorded = inbox.putIfAbsent(eventId, payloadDigest);
    if (recorded == null) {
      return JdbcInbox.Registration.RECORDED;
    }
    return recorded.equals(payloadDigest)
        ? JdbcInbox.Registration.DUPLICATE
        : JdbcInbox.Registration.DIGEST_MISMATCH;
  }

  @Override
  public void incidentReported(Incident incident, GeoPoint location) {
    reported.add(incident);
  }

  @Override
  public void statusChanged(Incident incident) {
    statusChanges.add(incident);
  }
}
