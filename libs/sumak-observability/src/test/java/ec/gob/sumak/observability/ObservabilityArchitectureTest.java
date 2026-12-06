package ec.gob.sumak.observability;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import ec.gob.sumak.logging.LoggingArchRules;

/** The library itself follows the logging and vendor-SDK standards. */
@AnalyzeClasses(
    packages = "ec.gob.sumak.observability",
    importOptions = ImportOption.DoNotIncludeTests.class)
class ObservabilityArchitectureTest {
  @ArchTest static final ArchRule NO_SYSTEM_STREAMS = LoggingArchRules.NO_SYSTEM_STREAMS;

  @ArchTest static final ArchRule NO_PRINT_STACK_TRACE = LoggingArchRules.NO_PRINT_STACK_TRACE;

  @ArchTest static final ArchRule NO_JUL = LoggingArchRules.NO_JAVA_UTIL_LOGGING;

  @ArchTest static final ArchRule NO_VENDOR_SDKS = ObservabilityArchRules.NO_VENDOR_TELEMETRY_SDKS;
}
