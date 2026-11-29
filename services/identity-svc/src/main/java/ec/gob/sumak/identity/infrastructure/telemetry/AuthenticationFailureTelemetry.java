package ec.gob.sumak.identity.infrastructure.telemetry;

import ec.gob.sumak.identity.application.port.AuthenticationFailedException;
import ec.gob.sumak.identity.application.port.AuthenticationFailureLog;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Signal for rejected authentication, accepting no token, claim or subject. */
public final class AuthenticationFailureTelemetry implements AuthenticationFailureLog {
  public static final String METER_NAME = "identity.authentication.failures";

  private static final Logger LOG = LoggerFactory.getLogger("identity.authentication");

  private final MeterRegistry meters;

  public AuthenticationFailureTelemetry(MeterRegistry meters) {
    this.meters = Objects.requireNonNull(meters, "meters");
  }

  @Override
  public void record(AuthenticationFailedException.Reason reason) {
    meters.counter(METER_NAME, "reason", reason.name()).increment();
    LOG.atWarn()
        .addKeyValue("reason", reason.name())
        .addKeyValue("error_code", "AUTHENTICATION_FAILED")
        .log("identity authentication rejected");
  }
}
