package ec.gob.sumak.observability;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.jupiter.api.Test;

/** Proves the reusable rules detect violations (negative) and accept clean code (positive). */
class ObservabilityArchRulesTest {
  @SuppressWarnings("unused")
  static class XRayOffender {
    void a() {
      com.amazonaws.xray.AWSXRay.beginSegment("x");
    }
  }

  @SuppressWarnings("unused")
  static class CloudWatchOffender {
    void a() {
      software.amazon.awssdk.services.cloudwatch.CloudWatchClient.create();
    }
  }

  @SuppressWarnings("unused")
  static class ExporterOffender {
    void a() {
      io.opentelemetry.exporter.otlp.trace.OtlpGrpcSpanExporter.builder();
    }
  }

  @SuppressWarnings("unused")
  static class CleanService {
    void a() {
      io.opentelemetry.api.GlobalOpenTelemetry.getTracer("x");
    }
  }

  private static JavaClasses of(Class<?>... types) {
    return new ClassFileImporter().importClasses(types);
  }

  @Test
  void rejectsXRaySdk() {
    assertThatThrownBy(
            () -> ObservabilityArchRules.NO_VENDOR_TELEMETRY_SDKS.check(of(XRayOffender.class)))
        .isInstanceOf(AssertionError.class);
  }

  @Test
  void rejectsCloudWatchSdk() {
    assertThatThrownBy(
            () ->
                ObservabilityArchRules.NO_VENDOR_TELEMETRY_SDKS.check(of(CloudWatchOffender.class)))
        .isInstanceOf(AssertionError.class);
  }

  @Test
  void rejectsDirectOtelExporters() {
    assertThatThrownBy(
            () -> ObservabilityArchRules.NO_DIRECT_OTEL_EXPORTERS.check(of(ExporterOffender.class)))
        .isInstanceOf(AssertionError.class);
  }

  @Test
  void acceptsServiceCodeUsingOnlyTheOtelApi() {
    assertThatCode(
            () -> {
              ObservabilityArchRules.NO_VENDOR_TELEMETRY_SDKS.check(of(CleanService.class));
              ObservabilityArchRules.NO_DIRECT_OTEL_EXPORTERS.check(of(CleanService.class));
            })
        .doesNotThrowAnyException();
  }
}
