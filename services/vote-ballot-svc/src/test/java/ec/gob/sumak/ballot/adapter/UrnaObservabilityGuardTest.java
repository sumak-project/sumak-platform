package ec.gob.sumak.ballot.adapter;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

class UrnaObservabilityGuardTest {
  @Test
  void acceptsAnEnvironmentWithoutOpenTelemetryConfiguration() {
    assertThatCode(() -> UrnaObservabilityGuard.verify(Map.of("SUMAK_ENV", "dev")))
        .doesNotThrowAnyException();
  }

  @Test
  void acceptsTheSdkExplicitlyDisabled() {
    assertThatCode(() -> UrnaObservabilityGuard.verify(Map.of("OTEL_SDK_DISABLED", "true")))
        .doesNotThrowAnyException();
  }

  @Test
  void refusesToStartWhenAnExporterEndpointIsInjected() {
    assertThatThrownBy(
            () ->
                UrnaObservabilityGuard.verify(
                    Map.of("OTEL_EXPORTER_OTLP_ENDPOINT", "http://collector:4317")))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("OTEL_EXPORTER_OTLP_ENDPOINT")
        .hasMessageNotContaining("collector");
  }

  @Test
  void refusesAnyOtherOpenTelemetryVariable() {
    assertThatThrownBy(
            () -> UrnaObservabilityGuard.verify(Map.of("OTEL_TRACES_SAMPLER_ARG", "1.0")))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void ignoresBlankValues() {
    assertThatCode(() -> UrnaObservabilityGuard.verify(Map.of("OTEL_EXPORTER_OTLP_ENDPOINT", " ")))
        .doesNotThrowAnyException();
  }
}
