package ec.gob.sumak.voteeligibility.architecture;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackages;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** Hexagonal direction, service ownership and no business REST for vote-eligibility-svc. */
@AnalyzeClasses(
    packages = "ec.gob.sumak.voteeligibility",
    importOptions = {ImportOption.DoNotIncludeTests.class, ImportOption.DoNotIncludeJars.class})
class HexagonalArchitectureTest {
  private static final String ROOT = "ec.gob.sumak.voteeligibility";

  @ArchTest
  static final ArchRule DOMAIN_IS_INNERMOST =
      noClasses()
          .that()
          .resideInAPackage(ROOT + ".domain..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              ROOT + ".application..", ROOT + ".adapter..", "org.slf4j..", "org.springframework..");

  @ArchTest
  static final ArchRule CORE_HAS_NO_ADAPTER_OR_FRAMEWORK =
      noClasses()
          .that()
          .resideInAnyPackage(ROOT + ".domain..", ROOT + ".application..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              ROOT + ".adapter..",
              "org.springframework..",
              "io.grpc..",
              "com.google.protobuf..",
              "software.amazon.awssdk..",
              "org.apache.kafka..",
              "java.sql..",
              "tools.jackson..",
              "ec.gob.sumak.contracts..");

  /** The cloud SDK is isolated in the outbound adapters (key custody, ADR-0025). */
  @ArchTest
  static final ArchRule AWS_SDK_ONLY_IN_OUTBOUND_ADAPTERS =
      noClasses()
          .that()
          .resideOutsideOfPackage(ROOT + ".adapter.out..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("software.amazon.awssdk..");

  @ArchTest
  static final ArchRule INBOUND_DOES_NOT_USE_OUTBOUND =
      noClasses()
          .that()
          .resideInAPackage(ROOT + ".adapter.in..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage(ROOT + ".adapter.out..")
          // No inbound adapter exists in the scaffold slice.
          .allowEmptyShould(true);

  @ArchTest
  static final ArchRule NO_FOREIGN_SERVICE_CODE =
      noClasses()
          .should()
          .dependOnClassesThat(
              resideInAPackage("ec.gob.sumak..")
                  .and(
                      resideOutsideOfPackages(
                          ROOT + "..",
                          "ec.gob.sumak.contracts..",
                          "ec.gob.sumak.logging..",
                          "ec.gob.sumak.messaging..",
                          "ec.gob.sumak.support..",
                          "ec.gob.sumak.observability..",
                          "ec.gob.sumak.resilience..")));

  @ArchTest
  static final ArchRule NO_REST_OR_JPA =
      noClasses()
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "org.springframework.web.bind..",
              "org.springframework.stereotype..",
              "jakarta.ws.rs..",
              "jakarta.persistence..",
              "org.hibernate..");

  @ArchTest
  static final ArchRule NO_PACKAGE_CYCLES =
      slices().matching(ROOT + ".(*)..").should().beFreeOfCycles();

  /** A rule must fail on a violating class, otherwise it could pass on an empty selection. */
  @ArchTest
  static void rulesRejectAViolatingClass(com.tngtech.archunit.core.domain.JavaClasses ignored) {
    var violating =
        new com.tngtech.archunit.core.importer.ClassFileImporter().importClasses(Leaky.class);
    assertThatThrownBy(
            () ->
                noClasses()
                    .should()
                    .dependOnClassesThat()
                    .resideInAPackage(ROOT + ".application..")
                    .check(violating))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("Leaky");
  }

  /** Stand-in class that depends on an application type, only for the negative check. */
  static final class Leaky {
    ec.gob.sumak.voteeligibility.application.port.VoteProcessRepository leak;
  }
}
