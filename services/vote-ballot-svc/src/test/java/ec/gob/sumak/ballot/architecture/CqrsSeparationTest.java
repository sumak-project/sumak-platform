package ec.gob.sumak.ballot.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * ADR-0014: vote-ballot-svc has only the command side in this slice (install, seal). The sealed
 * manifest read and the ballot stream (slice 3) will live in a {@code query} package that must
 * never reach the command side or write through JDBC.
 */
@AnalyzeClasses(
    packages = "ec.gob.sumak.ballot",
    importOptions = {ImportOption.DoNotIncludeTests.class, ImportOption.DoNotIncludeJars.class})
class CqrsSeparationTest {
  private static final String ROOT = "ec.gob.sumak.ballot";

  @ArchTest
  static final ArchRule QUERY_NEVER_USES_THE_COMMAND_SIDE =
      noClasses()
          .that()
          .resideInAPackage(ROOT + ".query..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(ROOT + ".domain..", ROOT + ".application..", ROOT + ".adapter..")
          .allowEmptyShould(true);

  @ArchTest
  static final ArchRule COMMAND_NEVER_USES_THE_QUERY_SIDE =
      noClasses()
          .that()
          .resideInAnyPackage(ROOT + ".domain..", ROOT + ".application..", ROOT + ".adapter..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage(ROOT + ".query..")
          .allowEmptyShould(true);
}
