package ec.gob.sumak.logging;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

@AnalyzeClasses(
    packages = "ec.gob.sumak.logging",
    importOptions = ImportOption.DoNotIncludeTests.class)
class LoggingArchitectureTest {
  @ArchTest static final ArchRule noSystemStreams = LoggingArchRules.NO_SYSTEM_STREAMS;

  @ArchTest static final ArchRule noPrintStackTrace = LoggingArchRules.NO_PRINT_STACK_TRACE;

  @ArchTest static final ArchRule noJul = LoggingArchRules.NO_JAVA_UTIL_LOGGING;
}
