package ec.gob.sumak.works.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** SCRUM-364: the funds saga keeps the hexagon; the consumer reaches state only by the service. */
@AnalyzeClasses(
    packages = "ec.gob.sumak.works",
    importOptions = {ImportOption.DoNotIncludeTests.class, ImportOption.DoNotIncludeJars.class})
class FundsSagaArchitectureTest {
  private static final String ROOT = "ec.gob.sumak.works";
  private static final String CONSUMER = ROOT + ".adapter.in.kafka..";

  @ArchTest
  static final ArchRule CONSUMER_HAS_NO_DATABASE_ACCESS =
      noClasses()
          .that()
          .resideInAPackage(CONSUMER)
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "java.sql..", "javax.sql..", "org.springframework.jdbc..", ROOT + ".adapter.out..");

  @ArchTest
  static final ArchRule CONSUMER_DOES_NOT_TOUCH_PORTS_OR_DOMAIN_STATE =
      noClasses()
          .that()
          .resideInAPackage(CONSUMER)
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(ROOT + ".application.port..", ROOT + ".domain..");

  @ArchTest
  static final ArchRule SAGA_CORE_HAS_NO_MESSAGING_BACKEND =
      noClasses()
          .that()
          .resideInAnyPackage(ROOT + ".domain..", ROOT + ".application..")
          .and(
              com.tngtech.archunit.base.DescribedPredicate.or(
                  com.tngtech.archunit.core.domain.JavaClass.Predicates.simpleNameContaining(
                      "Voucher"),
                  com.tngtech.archunit.core.domain.JavaClass.Predicates.simpleNameContaining(
                      "FundsOutcome")))
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("org.apache.kafka..", "ec.gob.sumak.messaging..", "tools.jackson..");

  /** A rule must fail on a violating class, otherwise it could pass on an empty selection. */
  @ArchTest
  static void rulesRejectAViolatingClass(com.tngtech.archunit.core.domain.JavaClasses ignored) {
    var violating = new ClassFileImporter().importClasses(Leaky.class);
    assertThatThrownBy(
            () ->
                noClasses()
                    .that()
                    .haveSimpleName("Leaky")
                    .should()
                    .dependOnClassesThat()
                    .resideInAnyPackage("java.sql..")
                    .check(violating))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("Leaky");
  }

  /** Stand-in for a consumer that reads the database, only for the negative check. */
  static final class Leaky {
    java.sql.Connection leak;
  }
}
