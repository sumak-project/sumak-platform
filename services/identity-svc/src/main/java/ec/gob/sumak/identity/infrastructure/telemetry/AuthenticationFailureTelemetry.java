package ec.gob.sumak.identity.infrastructure.telemetry;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Signal for rejected authentication, to be called by the token validation adapter. It accepts no
 * token, claim or subject.
 */
public final class AuthenticationFailureTelemetry {
  public static final String METER_NAME = "identity.authentication.failures";

  /** Why authentication was rejected. */
  public enum Reason {
    MISSING_CREDENTIALS,
    INVALID_CREDENTIALS,
    EXPIRED_CREDENTIALS
  }

  private static final Logger LOG = LoggerFactory.getLogger("identity.authentication");

  private final MeterRegistry meters;

  public AuthenticationFailureTelemetry(MeterRegistry meters) {
    this.meters = Objects.requireNonNull(meters, "meters");
  }

  public void record(Reason reason) {
    meters.counter(METER_NAME, "reason", reason.name()).increment();
    LOG.atWarn()
        .addKeyValue("reason", reason.name())
        .addKeyValue("error_code", "AUTHENTICATION_FAILED")
        .log("identity authentication rejected");
  }
}
