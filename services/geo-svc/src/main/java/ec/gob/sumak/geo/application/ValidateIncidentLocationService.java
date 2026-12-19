package ec.gob.sumak.geo.application;

import ec.gob.sumak.geo.application.port.EventInbox;
import ec.gob.sumak.geo.application.port.TerritoryReader;
import ec.gob.sumak.geo.application.port.UnitOfWork;
import ec.gob.sumak.geo.application.port.ValidationOutbox;
import ec.gob.sumak.geo.domain.LocationDecision;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Inbox, spatial rule and result event in one local transaction. The point is never stored. */
public class ValidateIncidentLocationService {
  private static final Logger LOG = LoggerFactory.getLogger(ValidateIncidentLocationService.class);
  private static final String OPERATION = "validate_incident_location";

  public enum Outcome {
    VALIDATED,
    REJECTED,
    DUPLICATE
  }

  private final UnitOfWork unitOfWork;
  private final EventInbox inbox;
  private final TerritoryReader territory;
  private final ValidationOutbox outbox;
  private final Rules rules;

  public record Rules(Clock clock, double maxAccuracyMeters) {}

  public ValidateIncidentLocationService(
      UnitOfWork unitOfWork,
      EventInbox inbox,
      TerritoryReader territory,
      ValidationOutbox outbox,
      Rules rules) {
    this.unitOfWork = unitOfWork;
    this.inbox = inbox;
    this.territory = territory;
    this.outbox = outbox;
    this.rules = rules;
  }

  public Outcome validate(IncidentReport report) {
    return unitOfWork.inTransaction(() -> apply(report));
  }

  private Outcome apply(IncidentReport report) {
    var registration = inbox.register(report.eventId(), "IncidentReported", report.payloadDigest());
    if (registration == EventInbox.Registration.DIGEST_MISMATCH) {
      throw new EventIntegrityException("event id reused with other content");
    }
    if (registration == EventInbox.Registration.DUPLICATE) {
      return Outcome.DUPLICATE;
    }
    var decision =
        LocationDecision.decide(
            report.point(), rules.maxAccuracyMeters(), territory::parishCovering);
    var event =
        ValidationEvents.of(
            report,
            decision,
            UUID.randomUUID(),
            rules.clock().instant().truncatedTo(ChronoUnit.MICROS));
    outbox.append(event);
    LOG.atInfo()
        .addKeyValue("operation", OPERATION)
        .log("{} recorded for incident_ref={}", event.eventType(), report.incidentRef());
    return decision instanceof LocationDecision.Validated ? Outcome.VALIDATED : Outcome.REJECTED;
  }
}
