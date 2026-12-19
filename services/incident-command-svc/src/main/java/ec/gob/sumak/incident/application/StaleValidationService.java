package ec.gob.sumak.incident.application;

import ec.gob.sumak.incident.application.port.IncidentStore;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * ADR-0022: after the 24 hour topic retention a report still VALIDATING cannot be recovered from
 * the topic, so it is raised as an ERROR. Timeout or republication are still to be defined.
 */
public final class StaleValidationService {
  private static final Logger LOG = LoggerFactory.getLogger(StaleValidationService.class);

  private final IncidentStore incidents;
  private final Duration staleAfter;
  private final Clock clock;

  public StaleValidationService(IncidentStore incidents, Duration staleAfter, Clock clock) {
    this.incidents = incidents;
    this.staleAfter = staleAfter;
    this.clock = clock;
  }

  public long check() {
    long stale = incidents.countValidatingSince(clock.instant().minus(staleAfter));
    if (stale > 0) {
      LOG.atError()
          .addKeyValue("operation", "stale_validation_check")
          .addKeyValue("error_code", "VALIDATION_STALE")
          .addKeyValue("severity", "high")
          .log("{} incident(s) are still validating after {}", stale, staleAfter);
    } else {
      LOG.atDebug().addKeyValue("operation", "stale_validation_check").log("No stale incident");
    }
    return stale;
  }
}
