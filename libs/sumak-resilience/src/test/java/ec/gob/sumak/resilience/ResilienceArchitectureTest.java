package ec.gob.sumak.resilience;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import ec.gob.sumak.logging.LoggingArchRules;
import ec.gob.sumak.observability.ObservabilityArchRules;

/** The library follows the logging, vendor-SDK and OpenTelemetry-API-only standards. */
@AnalyzeClasses(
    packages = "ec.gob.sumak.resilience",
    importOptions = ImportOption.DoNotIncludeTests.class)
class ResilienceArchitectureTest {
  @ArchTest static final ArchRule NO_SYSTEM_STREAMS = LoggingArchRules.NO_SYSTEM_STREAMS;

  @ArchTest static final ArchRule NO_PRINT_STACK_TRACE = LoggingArchRules.NO_PRINT_STACK_TRACE;

  @ArchTest static final ArchRule NO_JUL = LoggingArchRules.NO_JAVA_UTIL_LOGGING;

  @ArchTest static final ArchRule NO_VENDOR_SDKS = ObservabilityArchRules.NO_VENDOR_TELEMETRY_SDKS;

  @ArchTest static final ArchRule NO_EXPORTERS = ObservabilityArchRules.NO_DIRECT_OTEL_EXPORTERS;

  @ArchTest
  static final ArchRule OTEL_API_ONLY =
      noClasses()
          .should()
          .dependOnClassesThat()
          .resideInAPackage("io.opentelemetry.sdk..")
          .because("instrumentation uses the OTel API; the SDK belongs to sumak-observability");

  @ArchTest
  static final ArchRule NO_RESILIENCE_FRAMEWORK =
      noClasses()
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("io.github.resilience4j..", "org.springframework..")
          .because("no framework lock-in: the library is plain Java");
}
