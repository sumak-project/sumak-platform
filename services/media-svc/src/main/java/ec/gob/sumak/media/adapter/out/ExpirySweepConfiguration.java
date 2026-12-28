package ec.gob.sumak.media.adapter.out;

import ec.gob.sumak.logging.CorrelationId;
import ec.gob.sumak.media.adapter.MediaTelemetry;
import ec.gob.sumak.media.application.ExpireUploadIntentsService;
import io.opentelemetry.api.trace.SpanKind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Periodic sweep that closes upload intents nobody finished. Off unless explicitly enabled. */
@Configuration(proxyBeanMethods = false)
@Profile("!migration")
@ConditionalOnProperty(name = "sumak.media.expiry.enabled", havingValue = "true")
@EnableScheduling
class ExpirySweepConfiguration {

  @Bean
  ExpirySweepSchedule expirySweepSchedule(
      ExpireUploadIntentsService expiry, MediaTelemetry telemetry) {
    return new ExpirySweepSchedule(expiry, telemetry);
  }

  static final class ExpirySweepSchedule {
    private static final Logger LOG = LoggerFactory.getLogger(ExpirySweepSchedule.class);

    private final ExpireUploadIntentsService expiry;
    private final MediaTelemetry telemetry;

    ExpirySweepSchedule(ExpireUploadIntentsService expiry, MediaTelemetry telemetry) {
      this.expiry = expiry;
      this.telemetry = telemetry;
    }

    @Scheduled(fixedDelayString = "${sumak.media.expiry.delay:PT5M}")
    void run() {
      try (var scope = CorrelationId.open(null)) {
        var span = telemetry.start("expire_upload_intents", SpanKind.INTERNAL, null);
        try (var current = span.makeCurrent();
            var mdc = telemetry.mdc(span)) {
          int closed = expiry.expireDue();
          LOG.atInfo()
              .addKeyValue("operation", "expire_upload_intents")
              .log("expiry sweep closed {} intents", closed);
        } catch (RuntimeException failure) {
          MediaTelemetry.fail(span, failure);
          throw failure;
        } finally {
          span.end();
        }
      } catch (RuntimeException failure) {
        LOG.atError()
            .addKeyValue("operation", "expire_upload_intents")
            .addKeyValue("error_code", "EXPIRY_PASS_FAILED")
            .log("expiry sweep failed: {}", failure.getClass().getSimpleName());
      }
    }
  }
}
