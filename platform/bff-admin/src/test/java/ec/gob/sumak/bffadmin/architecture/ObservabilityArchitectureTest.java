package ec.gob.sumak.bffadmin.architecture;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import ec.gob.sumak.observability.ObservabilityArchRules;

/** ADR-0008 (SCRUM-192): OTLP only through sumak-observability, no vendor telemetry SDK. */
@AnalyzeClasses(
    packages = "ec.gob.sumak.bffadmin",
    importOptions = ImportOption.DoNotIncludeTests.class)
class ObservabilityArchitectureTest {
  @ArchTest
  static final ArchRule NO_VENDOR_TELEMETRY_SDKS = ObservabilityArchRules.NO_VENDOR_TELEMETRY_SDKS;

  @ArchTest
  static final ArchRule NO_DIRECT_OTEL_EXPORTERS = ObservabilityArchRules.NO_DIRECT_OTEL_EXPORTERS;
}
