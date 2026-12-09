package ec.gob.sumak.observability;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.sdk.logs.data.LogRecordData;
import io.opentelemetry.sdk.testing.exporter.InMemoryLogRecordExporter;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

class LogExportTest {
  private static final Logger LOG = LoggerFactory.getLogger(LogExportTest.class);
  private final InMemoryLogRecordExporter logs = InMemoryLogRecordExporter.create();
  private SumakObservability obs;

  @AfterEach
  void tearDown() {
    if (obs != null) {
      obs.close();
    }
  }

  @Test
  void sdkLoggerProviderSanitizesBodyBeforeExport() {
    obs =
        SumakObservability.create(
            ObservabilityConfig.fromEnv(Map.of("SUMAK_ENV", "dev"), "identity-svc"),
            InMemorySpanExporter.create(),
            logs);
    var logger = obs.openTelemetry().getLogsBridge().get("test");
    logger
        .logRecordBuilder()
        .setBody("login with Authorization: Bearer eyJhbGciOiJSUzI1NiJ9.abc.def done")
        .emit();
    obs.flush();
    List<LogRecordData> out = logs.getFinishedLogRecordItems();
    assertThat(out).hasSize(1);
    assertThat(out.get(0).getBodyValue().asString()).doesNotContain("eyJhbGci");
    assertThat(out.get(0).getResource().getAttribute(SumakObservability.SERVICE_NAME))
        .isEqualTo("identity-svc");
  }

  @Test
  void urnaModeHasNoLogExporter() {
    obs =
        SumakObservability.create(
            ObservabilityConfig.fromEnv(Map.of(), "urna-svc").asUrna(),
            InMemorySpanExporter.create(),
            logs);
    LOG.info("urna log must not be exported");
    obs.flush();
    assertThat(logs.getFinishedLogRecordItems()).isEmpty();
  }
}
