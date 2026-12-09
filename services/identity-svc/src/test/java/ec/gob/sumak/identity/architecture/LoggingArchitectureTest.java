package ec.gob.sumak.identity.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import ec.gob.sumak.identity.architecture.fixtures.infrastructure.directory.LoggingViolator;
import ec.gob.sumak.logging.LoggingArchRules;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Log guards of the logging standard (SCRUM-185): the shared rules run on production code and, as
 * negative evidence, on a fixture that violates every one of them.
 */
class LoggingArchitectureTest {
  private static final String ROOT = "ec.gob.sumak.identity";

  private static JavaClasses production;

  @BeforeAll
  static void importProduction() {
    production =
        new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_JARS)
            .importPackages(ROOT);
  }

  @Test
  void productionCodeNeverWritesToSystemStreams() {
    assertThat(production).isNotEmpty();
    LoggingArchRules.NO_SYSTEM_STREAMS.check(production);
  }

  @Test
  void productionCodeNeverPrintsStackTraces() {
    LoggingArchRules.NO_PRINT_STACK_TRACE.check(production);
  }

  @Test
  void productionCodeNeverUsesJavaUtilLogging() {
    LoggingArchRules.NO_JAVA_UTIL_LOGGING.check(production);
  }

  @Test
  void logbackIsOnlyReachedThroughTheSlf4jApi() {
    noClasses()
        .that()
        .resideOutsideOfPackage(ROOT + ".infrastructure.config..")
        .should()
        .dependOnClassesThat()
        .resideInAPackage("ch.qos.logback..")
        .because("call sites use SLF4J; Logback is configured only in logback.xml")
        .check(production);
  }

  @Test
  void theRulesRejectAViolatingFixture() {
    var fixture = new ClassFileImporter().importClasses(LoggingViolator.class);
    assertThatThrownBy(() -> LoggingArchRules.NO_SYSTEM_STREAMS.check(fixture))
        .isInstanceOf(AssertionError.class);
    assertThatThrownBy(() -> LoggingArchRules.NO_PRINT_STACK_TRACE.check(fixture))
        .isInstanceOf(AssertionError.class);
    assertThatThrownBy(() -> LoggingArchRules.NO_JAVA_UTIL_LOGGING.check(fixture))
        .isInstanceOf(AssertionError.class);
  }
}
