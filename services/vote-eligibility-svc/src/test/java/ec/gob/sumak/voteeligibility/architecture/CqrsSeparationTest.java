package ec.gob.sumak.voteeligibility.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * ADR-0014: command and query are separate modules inside vote-eligibility-svc; the query side
 * never touches the command side.
 */
@AnalyzeClasses(
    packages = "ec.gob.sumak.voteeligibility",
    importOptions = {ImportOption.DoNotIncludeTests.class, ImportOption.DoNotIncludeJars.class})
class CqrsSeparationTest {
  private static final String ROOT = "ec.gob.sumak.voteeligibility";

  @ArchTest
  static final ArchRule QUERY_NEVER_USES_THE_COMMAND_SIDE =
      noClasses()
          .that()
          .resideInAPackage(ROOT + ".query..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(ROOT + ".domain..", ROOT + ".application..", ROOT + ".adapter..");

  @ArchTest
  static final ArchRule QUERY_NEVER_USES_POSTGRESQL_ACCESS =
      noClasses()
          .that()
          .resideInAPackage(ROOT + ".query..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "jakarta.persistence..",
              "org.hibernate..",
              "java.sql..",
              "javax.sql..",
              "org.springframework.jdbc..",
              "org.springframework.data.jpa..",
              "org.flywaydb..",
              "org.postgresql..",
              "com.zaxxer.hikari..");

  @ArchTest
  static final ArchRule COMMAND_NEVER_USES_THE_QUERY_SIDE =
      noClasses()
          .that()
          .resideInAnyPackage(ROOT + ".domain..", ROOT + ".application..", ROOT + ".adapter..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage(ROOT + ".query..");

  /** A rule must fail on a violating class, otherwise it could pass on an empty selection. */
  @ArchTest
  static void rulesRejectAViolatingClass(JavaClasses ignored) {
    JavaClasses violating = new ClassFileImporter().importClasses(LeakyQuery.class);
    assertThatThrownBy(
            () ->
                noClasses()
                    .that()
                    .haveSimpleName("LeakyQuery")
                    .should()
                    .dependOnClassesThat()
                    .resideInAnyPackage("java.sql..")
                    .check(violating))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("LeakyQuery");
  }

  /** Stand-in for a query class that reads PostgreSQL, only for the negative check. */
  static final class LeakyQuery {
    java.sql.Connection leak;
  }
}
