package ec.gob.sumak.voteeligibility.adapter;

import ec.gob.sumak.observability.ObservabilityConfig;
import ec.gob.sumak.observability.SumakObservability;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * OpenTelemetry for vote-eligibility-svc (ADR-0008). OTLP only: {@code OTEL_EXPORTER_OTLP_ENDPOINT}
 * (absent: no exporter, spans still feed {@code trace_id}/{@code span_id} in the logs), {@code
 * OTEL_TRACES_SAMPLER_ARG} (default 1.0), {@code APP_VERSION}, {@code SUMAK_ENV}.
 */
@Configuration(proxyBeanMethods = false)
class ObservabilityConfiguration {
  private static final Logger LOG = LoggerFactory.getLogger(ObservabilityConfiguration.class);

  @Bean(destroyMethod = "close")
  SumakObservability sumakObservability() {
    var config = ObservabilityConfig.fromSystemEnv(VoteEligibilityTelemetry.SERVICE_NAME);
    LOG.atInfo()
        .addKeyValue("operation", "observability_init")
        .log(
            "OpenTelemetry configured: exporter endpoint present={}",
            config.otlpEndpoint() != null);
    return SumakObservability.create(config);
  }

  @Bean
  VoteEligibilityTelemetry voteEligibilityTelemetry(SumakObservability observability) {
    return VoteEligibilityTelemetry.of(observability);
  }
}
