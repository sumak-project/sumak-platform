package ec.gob.sumak.observability;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class ObservabilityConfigTest {
  @Test
  void usesSafeDefaultsWhenEnvironmentIsEmpty() {
    ObservabilityConfig c = ObservabilityConfig.fromEnv(Map.of(), "identity-svc");
    assertThat(c.serviceName()).isEqualTo("identity-svc");
    assertThat(c.serviceVersion()).isEqualTo("unknown");
    assertThat(c.environment()).isEqualTo("dev");
    assertThat(c.otlpEndpoint()).isNull();
    assertThat(c.samplingRatio()).isEqualTo(1.0d);
    assertThat(c.mode()).isEqualTo(ObservabilityMode.STANDARD);
  }

  @Test
  void readsEnvironmentVersionAndServiceName() {
    ObservabilityConfig c =
        ObservabilityConfig.fromEnv(
            Map.of("SUMAK_ENV", "QA", "APP_VERSION", "1.4.2", "OTEL_SERVICE_NAME", "config-svc"),
            "ignored");
    assertThat(c.environment()).isEqualTo("qa");
    assertThat(c.serviceVersion()).isEqualTo("1.4.2");
    assertThat(c.serviceName()).isEqualTo("config-svc");
  }

  @Test
  void sumakEnvironmentAliasIsUsedWhenPrimaryIsMissingAndPrimaryWins() {
    assertThat(ObservabilityConfig.fromEnv(Map.of("SUMAK_ENVIRONMENT", "prod"), "s").environment())
        .isEqualTo("prod");
    assertThat(
            ObservabilityConfig.fromEnv(Map.of("SUMAK_ENV", "qa", "SUMAK_ENVIRONMENT", "prod"), "s")
                .environment())
        .isEqualTo("qa");
  }

  @Test
  void unsafeResourceValuesFallBackToDefaults() {
    ObservabilityConfig c =
        ObservabilityConfig.fromEnv(
            Map.of("SUMAK_ENV", "dev;drop table", "APP_VERSION", "a b\nc"), "s");
    assertThat(c.environment()).isEqualTo("dev");
    assertThat(c.serviceVersion()).isEqualTo("unknown");
  }

  @Test
  void parsesSamplingRatio() {
    assertThat(ObservabilityConfig.parseRatio("0.25")).isEqualTo(0.25d);
    assertThat(ObservabilityConfig.parseRatio(" 0 ")).isEqualTo(0.0d);
    assertThat(ObservabilityConfig.parseRatio("1")).isEqualTo(1.0d);
    assertThat(ObservabilityConfig.parseRatio(null)).isEqualTo(1.0d);
    assertThat(ObservabilityConfig.parseRatio("  ")).isEqualTo(1.0d);
  }

  @Test
  void invalidSamplingRatiosUseTheDefault() {
    for (String bad : new String[] {"abc", "NaN", "-0.1", "1.5", "10%", "Infinity", "0,5"}) {
      assertThat(ObservabilityConfig.parseRatio(bad)).as(bad).isEqualTo(1.0d);
    }
  }

  @Test
  void endpointMustBeHttpWithoutCredentials() {
    assertThat(ObservabilityConfig.validateEndpoint("http://collector:4317"))
        .isEqualTo("http://collector:4317");
    assertThat(ObservabilityConfig.validateEndpoint("https://otel.internal:4318/"))
        .isEqualTo("https://otel.internal:4318/");
    assertThat(ObservabilityConfig.validateEndpoint(null)).isNull();
    assertThat(ObservabilityConfig.validateEndpoint("")).isNull();
    assertThat(ObservabilityConfig.validateEndpoint("ftp://collector")).isNull();
    assertThat(ObservabilityConfig.validateEndpoint("http://user:pw@collector:4317")).isNull();
    assertThat(ObservabilityConfig.validateEndpoint("http://collector:4317?sig=abc")).isNull();
    assertThat(ObservabilityConfig.validateEndpoint("not a uri")).isNull();
  }

  @Test
  void modeParsingFailsClosedToUrna() {
    assertThat(ObservabilityConfig.parseMode(null)).isEqualTo(ObservabilityMode.STANDARD);
    assertThat(ObservabilityConfig.parseMode("standard")).isEqualTo(ObservabilityMode.STANDARD);
    assertThat(ObservabilityConfig.parseMode("URNA")).isEqualTo(ObservabilityMode.URNA);
    assertThat(ObservabilityConfig.parseMode("typo")).isEqualTo(ObservabilityMode.URNA);
  }

  @Test
  void protocolDefaultsToGrpc() {
    assertThat(ObservabilityConfig.parseProtocol(null)).isEqualTo("grpc");
    assertThat(ObservabilityConfig.parseProtocol("HTTP/protobuf")).isEqualTo("http/protobuf");
    assertThat(ObservabilityConfig.parseProtocol("zipkin")).isEqualTo("grpc");
  }

  @Test
  void urnaModeFromEnvAndFromBuilderFlag() {
    assertThat(
            ObservabilityConfig.fromEnv(Map.of("SUMAK_OBSERVABILITY_MODE", "urna"), "s").isUrna())
        .isTrue();
    assertThat(ObservabilityConfig.fromEnv(Map.of(), "s").asUrna().isUrna()).isTrue();
  }
}
