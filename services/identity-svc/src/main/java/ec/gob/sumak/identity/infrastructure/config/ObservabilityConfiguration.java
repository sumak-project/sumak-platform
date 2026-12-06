package ec.gob.sumak.identity.infrastructure.config;

import ec.gob.sumak.observability.ObservabilityConfig;
import ec.gob.sumak.observability.SumakObservability;
import io.opentelemetry.api.OpenTelemetry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The single OpenTelemetry instance of the service (ADR-0008, SCRUM-192). Spring's Micrometer
 * tracing bridge reuses the {@link OpenTelemetry} bean below instead of building its own SDK, so
 * observations, gRPC, JDBC and Kafka spans share one sampler, sanitizer and OTLP exporter. Spans go
 * only to {@code OTEL_EXPORTER_OTLP_ENDPOINT}; without it spans exist for log correlation only.
 */
@Configuration(proxyBeanMethods = false)
class ObservabilityConfiguration {
  private static final Logger LOG = LoggerFactory.getLogger(ObservabilityConfiguration.class);

  @Bean(destroyMethod = "close")
  SumakObservability sumakObservability() {
    LOG.atInfo()
        .addKeyValue("operation", "identity.observability.init")
        .log("initialising shared OpenTelemetry");
    return SumakObservability.create(ObservabilityConfig.fromSystemEnv("identity-svc"));
  }

  @Bean
  OpenTelemetry openTelemetry(SumakObservability observability) {
    return observability.openTelemetry();
  }
}
