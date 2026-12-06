package ec.gob.sumak.identity.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import ec.gob.sumak.observability.ObservabilityArchRules;

/** ADR-0008 guards (SCRUM-192): OTLP only, one exporter owner, telemetry outside the core. */
@AnalyzeClasses(
    packages = "ec.gob.sumak.identity",
    importOptions = ImportOption.DoNotIncludeTests.class)
class ObservabilityArchitectureTest {
  @ArchTest static final ArchRule NO_VENDOR_SDKS = ObservabilityArchRules.NO_VENDOR_TELEMETRY_SDKS;

  @ArchTest
  static final ArchRule NO_DIRECT_EXPORTERS = ObservabilityArchRules.NO_DIRECT_OTEL_EXPORTERS;

  @ArchTest
  static final ArchRule NO_OTEL_SDK_IN_SERVICE =
      noClasses()
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("io.opentelemetry.sdk..")
          .because("the SDK is built only by sumak-observability");
}
