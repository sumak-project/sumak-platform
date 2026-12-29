package ec.gob.sumak.ballot.architecture;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackages;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** Hexagonal direction, service ownership and no business REST for vote-ballot-svc. */
@AnalyzeClasses(
    packages = "ec.gob.sumak.ballot",
    importOptions = {ImportOption.DoNotIncludeTests.class, ImportOption.DoNotIncludeJars.class})
class HexagonalArchitectureTest {
  private static final String ROOT = "ec.gob.sumak.ballot";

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
              "java.sql..",
              "ec.gob.sumak.contracts..");

  @ArchTest
  static final ArchRule INBOUND_DOES_NOT_USE_OUTBOUND =
      noClasses()
          .that()
          .resideInAPackage(ROOT + ".adapter.in..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage(ROOT + ".adapter.out..")
          // The inbound adapters arrive in the second slice of the module.
          .allowEmptyShould(true);

  @ArchTest
  static final ArchRule NO_FOREIGN_SERVICE_CODE =
      noClasses()
          .should()
          .dependOnClassesThat(
              resideInAPackage("ec.gob.sumak..")
                  .and(
                      resideOutsideOfPackages(
                          ROOT + "..", "ec.gob.sumak.contracts..", "ec.gob.sumak.logging..")));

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
}
