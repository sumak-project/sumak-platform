package ec.gob.sumak.config.adapter.out;

import ec.gob.sumak.config.application.port.ConfigRuleNotification;
import ec.gob.sumak.config.application.port.NotificationGateway;
import ec.gob.sumak.resilience.CircuitBreakerConfig;
import ec.gob.sumak.resilience.CircuitOpenException;
import ec.gob.sumak.resilience.Idempotency;
import ec.gob.sumak.resilience.OperationTimeoutException;
import ec.gob.sumak.resilience.ResiliencePipeline;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import java.time.Instant;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decorator around {@link SignedWebhookGateway}, using {@code libs/sumak-resilience}. The webhook
 * is a POST that can send a message, so it is NON_IDEMPOTENT: timeout and circuit breaker only,
 * never a retry here. Retrying, with its uncertainty about a possibly sent message, stays in the
 * delivery state machine of {@code NotificationWebhookService}; this decorator only maps what the
 * resilience policies decide to the {@link Attempt} outcomes that service already understands:
 *
 * <ul>
 *   <li>open circuit: {@code RETRY_NOT_SENT} (nothing left the service);
 *   <li>timeout: {@code RETRY_UNCERTAIN} (the request may have been sent).
 * </ul>
 *
 * Neither the URL, the credential, the destination nor the payload is logged.
 */
final class ResilientNotificationGateway implements NotificationGateway, AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(ResilientNotificationGateway.class);
  private static final String OPERATION = "webhook_send";

  private final NotificationGateway delegate;
  private final ResiliencePipeline pipeline;

  ResilientNotificationGateway(
      NotificationGateway delegate, ResilienceSettings settings, ResilienceTelemetry telemetry) {
    this.delegate = Objects.requireNonNull(delegate, "delegate");
    Objects.requireNonNull(settings, "settings");
    this.pipeline =
        ResiliencePipeline.builder("notification-webhook", Idempotency.NON_IDEMPOTENT)
            .telemetry(telemetry)
            .circuitBreaker(
                new CircuitBreakerConfig(
                    settings.failureThreshold(),
                    settings.openDuration(),
                    1,
                    ResilientNotificationGateway::isDependencyFailure))
            .timeout(settings.timeout())
            .build();
  }

  /** The gateway returns delivery problems instead of throwing; carries the attempt out. */
  private static final class DependencyFailure extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final transient Attempt attempt;

    DependencyFailure(Attempt attempt) {
      super("notification webhook unavailable", null, false, false);
      this.attempt = attempt;
    }
  }

  private static boolean isDependencyFailure(Throwable failure) {
    return failure instanceof DependencyFailure || failure instanceof OperationTimeoutException;
  }

  @Override
  public Attempt send(ConfigRuleNotification notification, Instant sentAt) {
    try {
      return pipeline.execute(
          () -> {
            var attempt = delegate.send(notification, sentAt);
            // The receiver or the network did not answer: the dependency is unhealthy.
            if (attempt.outcome() == Outcome.RETRY_UNCERTAIN) {
              throw new DependencyFailure(attempt);
            }
            return attempt;
          });
    } catch (DependencyFailure unhealthy) {
      return unhealthy.attempt;
    } catch (CircuitOpenException open) {
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "WEBHOOK_CIRCUIT_OPEN")
          .log("webhook attempt refused by the circuit breaker; nothing was sent");
      return new Attempt(Outcome.RETRY_NOT_SENT, "CIRCUIT_OPEN");
    } catch (OperationTimeoutException timeout) {
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "WEBHOOK_TIMEOUT")
          .log("webhook attempt exceeded the resilience timeout; delivery is uncertain");
      return new Attempt(Outcome.RETRY_UNCERTAIN, "TIMEOUT");
    }
  }

  @Override
  public void close() {
    if (delegate instanceof AutoCloseable closeable) {
      try {
        closeable.close();
      } catch (Exception failure) {
        LOG.atWarn()
            .addKeyValue("operation", OPERATION)
            .addKeyValue("error_code", "WEBHOOK_CLOSE_FAILED")
            .log("webhook gateway did not close cleanly: {}", failure.getClass().getSimpleName());
      }
    }
  }
}
