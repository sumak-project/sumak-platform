package ec.gob.sumak.bffadmin.architecture;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import ec.gob.sumak.logging.LoggingArchRules;

/** Logging standard (SCRUM-184): SLF4J only, no console streams. */
@AnalyzeClasses(
    packages = "ec.gob.sumak.bffadmin",
    importOptions = ImportOption.DoNotIncludeTests.class)
class LoggingArchitectureTest {
  @ArchTest static final ArchRule NO_SYSTEM_STREAMS = LoggingArchRules.NO_SYSTEM_STREAMS;

  @ArchTest static final ArchRule NO_PRINT_STACK_TRACE = LoggingArchRules.NO_PRINT_STACK_TRACE;

  @ArchTest static final ArchRule NO_JAVA_UTIL_LOGGING = LoggingArchRules.NO_JAVA_UTIL_LOGGING;
}
