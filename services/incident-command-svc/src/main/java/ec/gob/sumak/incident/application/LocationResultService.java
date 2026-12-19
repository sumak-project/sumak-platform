package ec.gob.sumak.incident.application;

import ec.gob.sumak.incident.application.port.EventInbox;
import ec.gob.sumak.incident.application.port.IncidentStore;
import ec.gob.sumak.incident.application.port.OutboxWriter;
import ec.gob.sumak.incident.application.port.UnitOfWork;
import ec.gob.sumak.incident.domain.Incident;
import ec.gob.sumak.incident.domain.IncidentStatus;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Applies the geo-svc answer: inbox record, state change, history and IncidentStatusChanged in one
 * transaction. It never creates a work.
 */
public final class LocationResultService {
  private static final Logger LOG = LoggerFactory.getLogger(LocationResultService.class);
  private static final String OPERATION = "apply_location_result";
  private static final UUID GEO_ACTOR =
      UUID.nameUUIDFromBytes("geo-svc".getBytes(StandardCharsets.UTF_8));

  /** What happened to the fact. */
  public enum Outcome {
    APPLIED,
    DUPLICATE,
    /** The incident was already decided. */
    IGNORED,
    DIGEST_MISMATCH
  }

  private final UnitOfWork unitOfWork;
  private final EventInbox inbox;
  private final IncidentStore incidents;
  private final OutboxWriter outbox;
  private final Clock clock;

  public LocationResultService(
      UnitOfWork unitOfWork,
      EventInbox inbox,
      IncidentStore incidents,
      OutboxWriter outbox,
      Clock clock) {
    this.unitOfWork = unitOfWork;
    this.inbox = inbox;
    this.incidents = incidents;
    this.outbox = outbox;
    this.clock = clock;
  }

  public Outcome apply(LocationResult result) {
    return unitOfWork.inTransaction(() -> applyInTransaction(result));
  }

  private Outcome applyInTransaction(LocationResult result) {
    switch (inbox.register(result.eventId(), result.eventType(), result.digest())) {
      case DUPLICATE -> {
        return Outcome.DUPLICATE;
      }
      case DIGEST_MISMATCH -> {
        return Outcome.DIGEST_MISMATCH;
      }
      case RECORDED -> LOG.atDebug().addKeyValue("operation", OPERATION).log("New event");
    }
    // An unknown incident rolls the inbox record back and goes to the dead-letter topic.
    var current = incidents.lock(result.incidentRef()).orElseThrow(EventRejectedException::new);
    if (current.status() != IncidentStatus.VALIDATING) {
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "INCIDENT_ALREADY_DECIDED")
          .log("Incident {} already decided; event {} ignored", current.id(), result.eventId());
      return Outcome.IGNORED;
    }
    if (result.aggregateVersion() != current.version()) {
      throw new EventRejectedException();
    }
    var decided = decide(current, result);
    incidents.update(decided);
    incidents.appendHistory(
        new IncidentStore.Transition(
            decided, current.status().name(), result.eventType(), GEO_ACTOR));
    outbox.statusChanged(decided);
    LOG.atInfo()
        .addKeyValue("operation", OPERATION)
        .log("Incident {} is now {}", decided.id(), decided.status());
    return Outcome.APPLIED;
  }

  private Incident decide(Incident current, LocationResult result) {
    var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    return LocationResult.VALIDATED.equals(result.eventType())
        ? current.accept(result.parishRef(), now)
        : current.reject(result.reasonCode(), now);
  }
}
