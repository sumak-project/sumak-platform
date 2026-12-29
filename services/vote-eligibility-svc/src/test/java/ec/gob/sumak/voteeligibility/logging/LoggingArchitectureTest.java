package ec.gob.sumak.voteeligibility.logging;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import ec.gob.sumak.logging.LoggingArchRules;

/** Log guards of the logging standard (AGENTS.md), applied to the production code. */
@AnalyzeClasses(
    packages = "ec.gob.sumak.voteeligibility",
    importOptions = {ImportOption.DoNotIncludeTests.class, ImportOption.DoNotIncludeJars.class})
class LoggingArchitectureTest {
  @ArchTest static final ArchRule NO_SYSTEM_STREAMS = LoggingArchRules.NO_SYSTEM_STREAMS;

  @ArchTest static final ArchRule NO_PRINT_STACK_TRACE = LoggingArchRules.NO_PRINT_STACK_TRACE;

  @ArchTest static final ArchRule NO_JAVA_UTIL_LOGGING = LoggingArchRules.NO_JAVA_UTIL_LOGGING;
}
