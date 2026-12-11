package ec.gob.sumak.bffadmin.telemetry;

import ec.gob.sumak.observability.ObservabilityConfig;
import ec.gob.sumak.observability.SumakObservability;
import io.opentelemetry.api.OpenTelemetry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The single OpenTelemetry instance of bff-admin (ADR-0008, SCRUM-192). Spans go only to {@code
 * OTEL_EXPORTER_OTLP_ENDPOINT}; without it spans exist for log correlation only. Sampling is 100%
 * by default ({@code OTEL_TRACES_SAMPLER_ARG}); the environment comes from {@code SUMAK_ENV} or
 * {@code SUMAK_ENVIRONMENT}.
 */
@Configuration(proxyBeanMethods = false)
class ObservabilityConfiguration {
  private static final Logger LOG = LoggerFactory.getLogger(ObservabilityConfiguration.class);

  @Bean(destroyMethod = "close")
  SumakObservability sumakObservability() {
    LOG.atInfo()
        .addKeyValue("operation", "bff_admin_observability_init")
        .log("initialising shared OpenTelemetry");
    return SumakObservability.create(ObservabilityConfig.fromSystemEnv("bff-admin"));
  }

  @Bean
  OpenTelemetry openTelemetry(SumakObservability observability) {
    return observability.openTelemetry();
  }
}
