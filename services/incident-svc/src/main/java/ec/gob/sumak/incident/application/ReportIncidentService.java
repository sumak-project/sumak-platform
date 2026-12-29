package ec.gob.sumak.incident.application;

import ec.gob.sumak.incident.application.port.CommandLog;
import ec.gob.sumak.incident.application.port.IncidentStore;
import ec.gob.sumak.incident.application.port.OutboxWriter;
import ec.gob.sumak.incident.application.port.UnitOfWork;
import ec.gob.sumak.incident.domain.Incident;
import ec.gob.sumak.incident.domain.IncidentStatus;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Stores a report as VALIDATING and appends IncidentReported in one transaction (ADR-0022).
 * Idempotent by command id and by (account, client operation id). No call to geo-svc.
 */
public final class ReportIncidentService {
  private static final Logger LOG = LoggerFactory.getLogger(ReportIncidentService.class);
  private static final String OPERATION = "report_incident";

  private final UnitOfWork unitOfWork;
  private final IncidentStore incidents;
  private final CommandLog commands;
  private final OutboxWriter outbox;
  private final Clock clock;

  public ReportIncidentService(
      UnitOfWork unitOfWork,
      IncidentStore incidents,
      CommandLog commands,
      OutboxWriter outbox,
      Clock clock) {
    this.unitOfWork = unitOfWork;
    this.incidents = incidents;
    this.commands = commands;
    this.outbox = outbox;
    this.clock = clock;
  }

  public Incident report(ReportIncidentCommand command) {
    Objects.requireNonNull(command.accountRef(), "accountRef");
    Objects.requireNonNull(command.commandId(), "commandId");
    var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    var incident =
        new Incident(
            UUID.randomUUID(),
            command.accountRef(),
            command.workRef(),
            command.category(),
            command.summary(),
            command.description(),
            null,
            IncidentStatus.VALIDATING,
            null,
            command.clientOperationId(),
            1,
            now,
            now,
            command.mediaIds());
    var digest = digest(command);
    return unitOfWork.inTransaction(() -> store(command, incident, digest));
  }

  private Incident store(ReportIncidentCommand command, Incident incident, String digest) {
    var account = command.accountRef();
    var earlier = commands.claim(account, command.commandId(), digest, incident.id());
    if (earlier.isPresent()) {
      requireSame(earlier.get().digest(), digest);
      LOG.atInfo()
          .addKeyValue("operation", OPERATION)
          .log("Repeated command {}: earlier result returned", command.commandId());
      return incidents
          .findOwned(account, earlier.get().resourceRef())
          .orElseThrow(IncidentNotFoundException::new);
    }
    if (!incidents.insert(incident, command.location(), digest)) {
      var existing =
          incidents
              .findByClientOperation(account, command.clientOperationId())
              .orElseThrow(IncidentNotFoundException::new);
      requireSame(existing.requestDigest(), digest);
      commands.repoint(account, command.commandId(), existing.incident().id());
      LOG.atInfo()
          .addKeyValue("operation", OPERATION)
          .log("Repeated client operation: incident {} returned", existing.incident().id());
      return existing.incident();
    }
    incidents.appendHistory(
        new IncidentStore.Transition(incident, null, "REPORTED", incident.reporterRef()));
    outbox.incidentReported(incident, command.location());
    LOG.atInfo()
        .addKeyValue("operation", OPERATION)
        .addKeyValue("media_count", incident.mediaIds().size())
        .log("Incident {} stored, waiting for location validation", incident.id());
    return incident;
  }

  private static void requireSame(String recorded, String digest) {
    if (!recorded.equals(digest)) {
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "IDEMPOTENCY_CONFLICT")
          .log("Idempotency key reused with another report");
      throw new IdempotencyConflictException();
    }
  }

  /** SHA-256 of the length-prefixed content, without the command id. */
  private static String digest(ReportIncidentCommand command) {
    var location = Objects.requireNonNull(command.location(), "location");
    var content = new StringBuilder();
    for (Object part :
        new Object[] {
          command.category(),
          command.summary(),
          command.description(),
          location.latitude(),
          location.longitude(),
          location.accuracyMeters(),
          command.workRef(),
          command.clientOperationId()
        }) {
      var text = String.valueOf(part);
      content.append(text.length()).append(':').append(text);
    }
    // Appended only when present so digests recorded before SCRUM-376 still match on replay.
    if (!command.mediaIds().isEmpty()) {
      var text = command.mediaIds().toString();
      content.append(text.length()).append(':').append(text);
    }
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256")
                  .digest(content.toString().getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 unavailable", impossible);
    }
  }
}
