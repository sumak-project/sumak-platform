package ec.gob.sumak.identity.infrastructure.telemetry;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Signal for an outbox event the broker did not acknowledge. It accepts no payload or key. */
public final class OutboxDeliveryLog {
  private static final Logger LOG = LoggerFactory.getLogger("identity.outbox");

  private OutboxDeliveryLog() {}

  public static void notAcknowledged(Class<? extends Exception> cause) {
    LOG.atWarn()
        .addKeyValue("operation", "identity.outbox.publish")
        .addKeyValue("outcome", "failure")
        .addKeyValue("error_code", "OUTBOX_NOT_ACKNOWLEDGED")
        .addKeyValue("reason", cause.getSimpleName())
        .log("identity outbox event not acknowledged");
  }
}
