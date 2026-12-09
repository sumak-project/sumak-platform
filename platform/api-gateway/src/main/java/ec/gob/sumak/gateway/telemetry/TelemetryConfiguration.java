package ec.gob.sumak.gateway.telemetry;

import ec.gob.sumak.observability.ObservabilityConfig;
import ec.gob.sumak.observability.SumakObservability;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Builds the shared OpenTelemetry instance from the environment ({@code OTEL_*}, {@code SUMAK_ENV},
 * {@code APP_VERSION}). Without {@code OTEL_EXPORTER_OTLP_ENDPOINT} spans still exist for log
 * correlation but nothing is exported. Spans leave only through OTLP.
 */
@Configuration(proxyBeanMethods = false)
class TelemetryConfiguration {
  private static final Logger LOG = LoggerFactory.getLogger(TelemetryConfiguration.class);

  @Bean(destroyMethod = "close")
  SumakObservability sumakObservability() {
    LOG.info("Creating OpenTelemetry for api-gateway");
    return SumakObservability.create(ObservabilityConfig.fromSystemEnv("api-gateway"));
  }

  @Bean
  GatewayTelemetry gatewayTelemetry(SumakObservability observability) {
    return GatewayTelemetry.of(observability);
  }
}
