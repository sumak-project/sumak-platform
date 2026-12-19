package ec.gob.sumak.incident.adapter.in;

import ec.gob.sumak.incident.adapter.IncidentTelemetry;
import ec.gob.sumak.incident.application.StaleValidationService;
import ec.gob.sumak.logging.CorrelationId;
import io.opentelemetry.api.trace.SpanKind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Periodic alert for reports stuck in VALIDATING. */
@Component
@Profile("!migration")
@EnableScheduling
class StaleValidationSchedule {
  private static final Logger LOG = LoggerFactory.getLogger(StaleValidationSchedule.class);

  private final StaleValidationService service;
  private final IncidentTelemetry telemetry;

  StaleValidationSchedule(StaleValidationService service, IncidentTelemetry telemetry) {
    this.service = service;
    this.telemetry = telemetry;
  }

  @Scheduled(
      initialDelayString = "${sumak.incident.validation.check-interval:PT10M}",
      fixedDelayString = "${sumak.incident.validation.check-interval:PT10M}")
  void run() {
    try (var scope = CorrelationId.open(null)) {
      var span = telemetry.start("stale_validation_check", SpanKind.INTERNAL, null);
      try (var current = span.makeCurrent();
          var mdc = telemetry.mdc(span)) {
        service.check();
      } catch (RuntimeException failure) {
        IncidentTelemetry.fail(span, failure);
        LOG.atError()
            .addKeyValue("operation", "stale_validation_check")
            .addKeyValue("error_code", "CHECK_FAILED")
            .log("Stale validation check failed: {}", failure.getClass().getSimpleName());
      } finally {
        span.end();
      }
    }
  }
}
